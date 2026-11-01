import type { APIRequestContext } from '@playwright/test';
import type { Pool } from 'pg';

import { expectInvalidParameters, expectProblem, type Problem, UUID_V7 } from '../../support/api';
import { bearer, ME, NO_STORE } from '../../support/auth';
import { makeAdmin } from '../../support/db';
import { expect, test } from '../../support/fixtures';
import { signIdToken, TEST_EMAIL } from '../../support/firebase';
import {
  ADMIN_PUBLISHERS,
  type AccountView,
  FORBIDDEN_DETAIL,
  INVALID_CODE,
  INVITATION,
  INVITATION_CODE,
  type PublisherCreated,
  publisherRow,
  type SignedIn,
  unknownInvitationCode,
} from '../../support/publishers';
import { HOUR_MICROS, ISO_DATE, ISO_UTC_INSTANT, storedMicros } from '../../support/time';

// The account of the signed-in user and the invitation code that links it to a publisher (M2-15 spec, sections 2.1, 5.1
// and 5.2; D2, N7). Every attempt at the invitation route spends one of the 30 a minute the backend accepts in total
// (support/invitation-budget.ts): the tests here spend 8, and the publishers that are not about the invitation are
// linked in SQL (support/publishers.ts, seedPublisher).

async function accountRows(db: Pool, uid: string): Promise<{ id: string; created_at: Date }[]> {
  const { rows } = await db.query<{ id: string; created_at: Date }>(
    'select id, created_at from account where firebase_uid = $1',
    [uid],
  );
  return rows;
}

/**
 * The code of `created`, renewed by the admin until it holds a 0 or a 1, the characters a person on the phone may read as
 * O, I or L (about half the codes hold one; each renewal cancels the previous code).
 */
async function codeWithZeroOrOne(request: APIRequestContext, admin: SignedIn, created: PublisherCreated) {
  let code = created.invitationCode;
  for (let renewal = 0; !/[01]/.test(code) && renewal < 30; renewal++) {
    const response = await request.post(`${ADMIN_PUBLISHERS}/${created.publisher.id}/invitation`, {
      headers: admin.headers,
    });
    expect(response.status(), await response.text()).toBe(201);
    code = ((await response.json()) as { invitationCode: string }).invitationCode;
  }
  expect(code).toMatch(/[01]/);
  return code;
}

/** The code as a person types what was read to them: lower case, spaces for hyphens, O for 0, I then L for 1. */
function asTypedAfterACall(code: string): string {
  return ` ${code.toLowerCase().replaceAll('-', '  ').replaceAll('0', 'o').replace('1', 'i').replaceAll('1', 'l')} `;
}

/** The 400 of a code that cannot be used: the same whatever the reason, and never the code itself. */
async function expectInvalidCode(response: Awaited<ReturnType<APIRequestContext['post']>>, sent?: string) {
  const problem = await expectInvalidParameters(response, ['code']);
  expect(problem.errors).toEqual([INVALID_CODE]);
  expect(problem.detail).toBe(`${INVALID_CODE.parameter}: ${INVALID_CODE.message}`);
  expect(response.headers()).toMatchObject(NO_STORE);
  if (sent !== undefined) {
    const text = await response.text();
    for (const form of [sent, sent.replaceAll('-', '')]) expect(text, 'the code is never quoted').not.toContain(form);
  }
  return problem;
}

const sameAnswer = ({ type, title, status, detail, instance, errors }: Problem) => ({
  type,
  title,
  status,
  detail,
  instance,
  errors,
});

test.describe('GET /api/v1/me (M2-15, D2)', () => {
  test('D2 creates the account on the first authenticated request, once, and shows neither the UID nor the e-mail', async ({
    request,
    users,
    db,
  }) => {
    const uid = users.uid();
    const headers = bearer(await signIdToken(uid));
    expect(await accountRows(db, uid), 'no account before the first request').toEqual([]);

    const first = await request.get(ME, { headers });

    expect(first.status(), await first.text()).toBe(200);
    expect(first.headers()).toMatchObject(NO_STORE);
    const account = (await first.json()) as AccountView;
    expect(account).toEqual({
      id: expect.stringMatching(UUID_V7),
      language: 'FR',
      isAdmin: false,
      publishers: [],
      createdAt: expect.stringMatching(ISO_UTC_INSTANT),
      lastActiveOn: expect.stringMatching(ISO_DATE),
    });
    const text = await first.text();
    for (const value of [uid, TEST_EMAIL]) expect(text, 'no UID nor e-mail in the answer').not.toContain(value);
    const rows = await accountRows(db, uid);
    expect(rows.map((row) => row.id)).toEqual([account.id]);
    expect(rows[0]?.created_at.getTime()).toBe(new Date(account.createdAt).getTime());

    await test.step('the next request finds the same account', async () => {
      const again = (await (await request.get(ME, { headers })).json()) as AccountView;

      expect(again).toEqual(account);
      expect(await accountRows(db, uid), 'still one account').toHaveLength(1);
    });
  });

  test('N7 reads isAdmin in the database, never in the token', async ({ request, users, db }) => {
    const uid = users.uid();
    const claims = { admin: true, isAdmin: true, is_admin: true, role: 'ADMIN', roles: ['ADMIN', 'PUBLISHER'] };
    const headers = bearer(await signIdToken(uid, { claims }));

    const account = (await (await request.get(ME, { headers })).json()) as AccountView;
    expect(account.isAdmin, 'role claims of the token are ignored').toBe(false);
    const problem = await expectProblem(await request.get(ADMIN_PUBLISHERS, { headers }), {
      status: 403,
      type: '/problems/forbidden',
      title: 'Forbidden',
    });
    expect(problem.detail).toBe(FORBIDDEN_DETAIL);

    await makeAdmin(db, uid);

    const admin = (await (await request.get(ME, { headers })).json()) as AccountView;
    expect(admin.isAdmin, 'is_admin set in the database, same token').toBe(true);
    expect(admin.id).toBe(account.id);
  });

  test('lists the active publisher rows of the account only, by organization name, with its reference person', async ({
    request,
    portal,
    db,
  }) => {
    const user = await portal.user();
    // Created in the reverse order of their names: the list is sorted by name, not by creation.
    const beta = await portal.mosque(`Mosquée Fictive Beta ${user.uid.slice(4, 12)}`);
    const alpha = await portal.mosque(`Mosquée Fictive Alpha ${user.uid.slice(4, 12)}`);
    const withdrawn = await portal.mosque('Mosquée Fictive Retirée', true);
    const revoked = await portal.mosque('Mosquée Fictive Révoquée');
    const expired = await portal.mosque('Mosquée Fictive Échue');
    const onBeta = await portal.seedPublisher(beta, { trusted: true, user });
    const onAlpha = await portal.seedPublisher(alpha, { user });
    await portal.seedPublisher(withdrawn, { user });
    const onRevoked = await portal.seedPublisher(revoked, { user });
    const onExpired = await portal.seedPublisher(expired, { user });
    await db.query(
      `update publisher set revoked_at = now(), purged_at = now(), reference_name = null, reference_phone = null
       where id = $1`,
      [onRevoked.id],
    );
    await db.query(
      `update publisher set verified_at = now() - interval '13 months', expires_at = now() - interval '1 month'
       where id = $1`,
      [onExpired.id],
    );

    const response = await request.get(ME, { headers: user.headers });

    expect(response.status(), await response.text()).toBe(200);
    const account = (await response.json()) as AccountView;
    expect(account.publishers).toEqual([
      {
        id: onAlpha.id,
        organization: { id: alpha.id, type: 'MOSQUE', name: alpha.name },
        referenceName: onAlpha.referenceName,
        referencePhone: onAlpha.referencePhone,
        testAnnouncementAt: null,
        trustedAt: null,
        expiresAt: expect.stringMatching(ISO_UTC_INSTANT),
      },
      {
        id: onBeta.id,
        organization: { id: beta.id, type: 'MOSQUE', name: beta.name },
        referenceName: onBeta.referenceName,
        referencePhone: onBeta.referencePhone,
        testAnnouncementAt: expect.stringMatching(ISO_UTC_INSTANT),
        trustedAt: expect.stringMatching(ISO_UTC_INSTANT),
        expiresAt: expect.stringMatching(ISO_UTC_INSTANT),
      },
    ]);
  });
});

test.describe('POST /api/v1/me/invitation (M2-15, D2)', () => {
  test('D2 accepts the code as typed after the call: lower case, spaces, O for 0, I and L for 1', async ({
    request,
    portal,
    db,
  }) => {
    const admin = await portal.admin();
    const mosque = await portal.mosque();
    const created = await portal.createPublisher(admin, mosque.id);
    const code = await codeWithZeroOrOne(request, admin, created);
    const user = await portal.user();

    const response = await portal.redeem(user, asTypedAfterACall(code));

    expect(response.status(), await response.text()).toBe(200);
    expect(response.headers()).toMatchObject(NO_STORE);
    const account = (await response.json()) as AccountView;
    expect(account.publishers.map((publisher) => publisher.organization)).toEqual([
      { id: mosque.id, type: 'MOSQUE', name: mosque.name },
    ]);
    const view = await portal.publisher(admin, created.publisher.id);
    expect(view).toMatchObject({ status: 'ACTIVE', linked: true, invitationExpiresAt: null });
    const row = await publisherRow(db, created.publisher.id);
    expect(row.invitation_code_hash, 'the code is erased once used').toBeNull();
    expect(row.account_id).toBe(account.id);
  });

  test('D2 refuses an unknown, a malformed or a missing code with the same 400, never quoting the code', async ({
    portal,
  }) => {
    const user = await portal.user();
    const unknown = unknownInvitationCode();
    // P14: U is not in Crockford's alphabet.
    const malformed = 'UUUU-UUUU-UUUU';

    const answers = [
      await expectInvalidCode(await portal.redeem(user, unknown), unknown),
      await expectInvalidCode(await portal.redeem(user, malformed), malformed),
      await expectInvalidCode(await portal.redeem(user, undefined)),
    ];

    const [first, ...others] = answers.map(sameAnswer);
    for (const other of others) expect(other, 'the same answer whatever the reason').toEqual(first);
    expect((await portal.me(user)).publishers).toEqual([]);
  });

  test('D2 refuses a code past its 72 hours with the same 400, and the team sees the invitation expired', async ({
    portal,
    db,
  }) => {
    const admin = await portal.admin();
    const created = await portal.createPublisher(admin, (await portal.mosque()).id);
    expect(created.invitationCode).toMatch(INVITATION_CODE);
    expect(storedMicros(created.invitationExpiresAt) - storedMicros(created.publisher.createdAt)).toBe(
      72n * HOUR_MICROS,
    );
    // No driven clock before M2-20: the deadline is moved to the past instead of the clock to the future.
    await db.query(`update publisher set invitation_expires_at = now() - interval '1 second' where id = $1`, [
      created.publisher.id,
    ]);
    const user = await portal.user();

    await expectInvalidCode(await portal.redeem(user, created.invitationCode), created.invitationCode);

    expect(await portal.publisher(admin, created.publisher.id)).toMatchObject({
      status: 'INVITATION_EXPIRED',
      linked: false,
    });
    expect((await portal.me(user)).publishers).toEqual([]);
  });

  test('D2 cancels the previous code when the team issues a new one', async ({ request, portal }) => {
    const admin = await portal.admin();
    const mosque = await portal.mosque();
    const created = await portal.createPublisher(admin, mosque.id);
    const renewal = await request.post(`${ADMIN_PUBLISHERS}/${created.publisher.id}/invitation`, {
      headers: admin.headers,
    });
    expect(renewal.status(), await renewal.text()).toBe(201);
    expect(renewal.headers()).toMatchObject(NO_STORE);
    const renewed = (await renewal.json()) as { invitationCode: string; invitationExpiresAt: string };
    expect(renewed).toEqual({
      invitationCode: expect.stringMatching(INVITATION_CODE),
      invitationExpiresAt: expect.stringMatching(ISO_UTC_INSTANT),
    });
    expect(renewed.invitationCode).not.toBe(created.invitationCode);
    const user = await portal.user();

    await expectInvalidCode(await portal.redeem(user, created.invitationCode), created.invitationCode);
    const response = await portal.redeem(user, renewed.invitationCode);

    expect(response.status(), await response.text()).toBe(200);
    expect(((await response.json()) as AccountView).publishers.map((publisher) => publisher.organization.id)).toEqual([
      mosque.id,
    ]);
  });

  test('D2 refuses the code of a revoked publisher with the same 400', async ({ request, portal, db }) => {
    const admin = await portal.admin();
    const created = await portal.createPublisher(admin, (await portal.mosque()).id);
    const revocation = await request.post(`${ADMIN_PUBLISHERS}/${created.publisher.id}/revocation`, {
      headers: admin.headers,
    });
    expect(revocation.status(), await revocation.text()).toBe(200);
    const user = await portal.user();

    await expectInvalidCode(await portal.redeem(user, created.invitationCode), created.invitationCode);

    expect((await publisherRow(db, created.publisher.id)).account_id).toBeNull();
  });

  test('refuses an unknown property next to the code, without linking anything', async ({ request, portal }) => {
    const admin = await portal.admin();
    const created = await portal.createPublisher(admin, (await portal.mosque()).id);
    const user = await portal.user();

    const response = await request.post(INVITATION, {
      headers: user.headers,
      data: { code: created.invitationCode, organizationId: created.publisher.organization.id },
    });

    const problem = await expectInvalidParameters(response, ['organizationId']);
    expect(problem.errors).toEqual([{ parameter: 'organizationId', message: 'unknown property' }]);
    expect(await response.text()).not.toContain(created.invitationCode);
    expect(await portal.publisher(admin, created.publisher.id)).toMatchObject({ status: 'INVITED', linked: false });
  });
});

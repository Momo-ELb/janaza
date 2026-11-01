import { randomUUID } from 'node:crypto';

import type { APIResponse } from '@playwright/test';

import { expectInvalidParameters, expectProblem, type Page, type Problem, UUID_V7 } from '../../support/api';
import { NO_STORE } from '../../support/auth';
import { expect, test } from '../../support/fixtures';
import {
  ADMIN_PUBLISHERS,
  type AccountView,
  type AdminPublisherView,
  announcementBody,
  announcementRow,
  auditRows,
  FORBIDDEN_DETAIL,
  INVITATION_CODE,
  PUBLISHER_ANNOUNCEMENTS,
  type PublisherCreated,
  publisherBody,
  publisherRow,
  referenceName,
  sha256Hex,
  type SignedIn,
  TEST_ANNOUNCEMENTS,
  testPhone,
} from '../../support/publishers';
import { HOUR_MICROS, ISO_UTC_INSTANT, storedMicros } from '../../support/time';

// The publishers as the team manages them, and the roles read in the database (M2-15 spec, sections 2, 4 and 5.3; D2,
// E1, N7; ADR 0003, point 3). The admin of each test gets is_admin in SQL, the only way outside the server command; the
// publishers that are not about the invitation are linked in SQL too (support/publishers.ts, seedPublisher), so that the
// tests spend 2 of the 30 invitation attempts a minute the backend accepts in total (support/invitation-budget.ts).

/** The 403 of a missing role: the same fixed problem for every route, never cached, without a Bearer challenge. */
async function expectForbidden(response: APIResponse): Promise<void> {
  const problem = await expectProblem(response, { status: 403, type: '/problems/forbidden', title: 'Forbidden' });
  expect(problem).toEqual({
    type: '/problems/forbidden',
    title: 'Forbidden',
    status: 403,
    detail: FORBIDDEN_DETAIL,
    instance: new URL(response.url()).pathname,
  });
  expect(response.headers()).toMatchObject(NO_STORE);
  expect(response.headers()['www-authenticate']).toBeUndefined();
}

/** The 409 of an action the state of the publisher forbids, with its fixed detail. */
async function expectConflict(response: APIResponse, detail: string): Promise<void> {
  const problem = await expectProblem(response, { status: 409, type: '/problems/conflict', title: 'Conflict' });
  expect(problem.detail).toBe(detail);
}

const NOT_TESTED_BY_THE_LINKED_ACCOUNT = 'the test announcement has not been made by the linked account';
const NOT_ACTIVE = 'the publisher is not active';

/** A random UUID of no publisher: what the 404 of an unknown id needs. */
const unknownId = (): string => randomUUID();

test.describe('Publishers managed by the team (M2-15; D2, E1, N7)', () => {
  test('D2 E1 creates a publisher, links it by its code, confirms it after its test announcement, then revokes it', async ({
    request,
    portal,
    db,
  }) => {
    const admin = await portal.admin();
    const adminAccount = await portal.me(admin);
    const mosque = await portal.mosque();
    const reference = { referenceName: referenceName(), referencePhone: testPhone() };
    const user = await portal.user();

    const created =
      await test.step('the team creates the publisher after the verification call: the code is shown once', async () => {
        const response = await request.post(ADMIN_PUBLISHERS, {
          headers: admin.headers,
          data: publisherBody(mosque.id, {
            ...reference,
            verificationMethod: 'IN_PERSON',
            verificationKind: 'MONITEUR',
            verificationNumber: '2019 0123.45',
          }),
        });

        expect(response.status(), await response.text()).toBe(201);
        expect(response.headers()).toMatchObject(NO_STORE);
        const body = (await response.json()) as PublisherCreated;
        expect(body).toEqual({
          publisher: {
            id: expect.stringMatching(UUID_V7),
            organization: { id: mosque.id, type: 'MOSQUE', name: mosque.name },
            status: 'INVITED',
            linked: false,
            ...reference,
            verificationMethod: 'IN_PERSON',
            verificationKind: 'MONITEUR',
            verificationNumber: '2019012345',
            verifiedAt: body.publisher.createdAt,
            verifiedBy: adminAccount.id,
            invitationExpiresAt: expect.stringMatching(ISO_UTC_INSTANT),
            testAnnouncementAt: null,
            trustedAt: null,
            expiresAt: expect.stringMatching(ISO_UTC_INSTANT),
            revokedAt: null,
            purgedAt: null,
            createdAt: expect.stringMatching(ISO_UTC_INSTANT),
          },
          invitationCode: expect.stringMatching(INVITATION_CODE),
          invitationExpiresAt: expect.stringMatching(ISO_UTC_INSTANT),
        });
        expect(storedMicros(body.publisher.invitationExpiresAt ?? '')).toBe(storedMicros(body.invitationExpiresAt));
        expect(
          storedMicros(body.invitationExpiresAt) - storedMicros(body.publisher.createdAt),
          'the code is valid 72 hours',
        ).toBe(72n * HOUR_MICROS);
        const createdAt = new Date(body.publisher.createdAt).getTime();
        const verificationDays = (new Date(body.publisher.expiresAt).getTime() - createdAt) / 86_400_000;
        expect(verificationDays, 'the verification lasts 12 months').toBeGreaterThanOrEqual(365);
        expect(verificationDays).toBeLessThanOrEqual(366);

        const code = body.invitationCode;
        const row = await publisherRow(db, body.publisher.id);
        expect(row.invitation_code_hash, 'only the SHA-256 of the code is stored').toBe(
          sha256Hex(code.replaceAll('-', '')),
        );
        for (const form of [code, code.replaceAll('-', '')]) expect(row.text).not.toContain(form);
        const view = await request.get(`${ADMIN_PUBLISHERS}/${body.publisher.id}`, { headers: admin.headers });
        expect(await view.json(), 'the view of the publisher, without the code').toEqual(body.publisher);
        const list = await request.get(ADMIN_PUBLISHERS, {
          headers: admin.headers,
          params: { organizationId: mosque.id },
        });
        expect(await list.text(), 'the code is shown once').not.toContain(code);
        return body;
      });

    const publisherId = created.publisher.id;
    const code = created.invitationCode;

    await test.step('the person links their account with the code, which works once', async () => {
      const response = await portal.redeem(user, code);

      expect(response.status(), await response.text()).toBe(200);
      const account = (await response.json()) as AccountView;
      expect(account.publishers).toEqual([
        {
          id: publisherId,
          organization: { id: mosque.id, type: 'MOSQUE', name: mosque.name },
          ...reference,
          testAnnouncementAt: null,
          trustedAt: null,
          expiresAt: created.publisher.expiresAt,
        },
      ]);
      expect(await portal.me(user)).toEqual(account);
      const view = await portal.publisher(admin, publisherId);
      expect(view).toMatchObject({ status: 'ACTIVE', linked: true, invitationExpiresAt: null });
      expect(Object.keys(view).sort(), 'neither the hash of the code nor the account').toEqual(
        Object.keys(created.publisher).sort(),
      );

      const again = await portal.redeem(await portal.user(), code);

      await expectInvalidParameters(again, ['code']);
      expect(await again.text()).not.toContain(code);
    });

    await test.step('the team cannot confirm it before a test announcement made by the linked account', async () => {
      const trust = () => request.post(`${ADMIN_PUBLISHERS}/${publisherId}/trust`, { headers: admin.headers });

      await expectConflict(await trust(), NOT_TESTED_BY_THE_LINKED_ACCOUNT);
      // A test announcement older than the link (privacy review 5.2, point 3): set in SQL, as no route can.
      await db.query(`update publisher set test_announcement_at = now() - interval '1 hour' where id = $1`, [
        publisherId,
      ]);
      await expectConflict(await trust(), NOT_TESTED_BY_THE_LINKED_ACCOUNT);
      const publication = await request.post(PUBLISHER_ANNOUNCEMENTS, {
        headers: user.headers,
        data: announcementBody(mosque.id),
      });
      const problem = await expectProblem(publication, {
        status: 403,
        type: '/problems/publisher-not-confirmed',
        title: 'Publisher not confirmed',
      });
      expect(problem.detail).toBe('Make the test announcement with the team first');
      expect(await portal.publisher(admin, publisherId)).toMatchObject({ status: 'ACTIVE', trustedAt: null });
    });

    await test.step('the person makes the test announcement, then the team confirms the publisher', async () => {
      const tested = await request.post(TEST_ANNOUNCEMENTS, {
        headers: user.headers,
        data: announcementBody(mosque.id),
      });
      expect(tested.status(), await tested.text()).toBe(200);
      const { testAnnouncementAt } = (await tested.json()) as { testAnnouncementAt: string };

      const trusted = await request.post(`${ADMIN_PUBLISHERS}/${publisherId}/trust`, { headers: admin.headers });

      expect(trusted.status(), await trusted.text()).toBe(200);
      expect(trusted.headers()).toMatchObject(NO_STORE);
      const view = (await trusted.json()) as AdminPublisherView;
      expect(view).toMatchObject({ status: 'TRUSTED', trustedAt: expect.stringMatching(ISO_UTC_INSTANT) });
      expect(storedMicros(view.testAnnouncementAt ?? ''), 'the time of the test announcement').toBe(
        storedMicros(testAnnouncementAt),
      );
      const again = await request.post(`${ADMIN_PUBLISHERS}/${publisherId}/trust`, { headers: admin.headers });
      expect(again.status(), 'idempotent').toBe(200);
      expect(await again.json()).toEqual(view);
      const [linked] = (await portal.me(user)).publishers;
      expect(linked?.trustedAt).toBe(view.trustedAt);
      expect(linked?.testAnnouncementAt).toBe(view.testAnnouncementAt);
    });

    const announcementId = await test.step('the confirmed publisher publishes', async () => {
      const published = await portal.publish(user, announcementBody(mosque.id));

      expect(published.announcement.status).toBe('PUBLISHED');
      return published.announcement.id;
    });

    await test.step('the team revokes it: the reference person is purged, the portal closed at the next request', async () => {
      const revoke = () => request.post(`${ADMIN_PUBLISHERS}/${publisherId}/revocation`, { headers: admin.headers });

      const response = await revoke();

      expect(response.status(), await response.text()).toBe(200);
      const view = (await response.json()) as AdminPublisherView;
      expect(view).toMatchObject({
        status: 'REVOKED',
        referenceName: null,
        referencePhone: null,
        revokedAt: expect.stringMatching(ISO_UTC_INSTANT),
        purgedAt: view.revokedAt,
      });
      expect(await (await revoke()).json(), 'idempotent').toEqual(view);
      const row = await publisherRow(db, publisherId);
      expect(row).toMatchObject({ reference_name: null, reference_phone: null, invitation_code_hash: null });
      expect(row.purged_at).not.toBeNull();
      expect((await portal.me(user)).publishers, 'no active publisher row any more').toEqual([]);
      await expectForbidden(
        await request.post(TEST_ANNOUNCEMENTS, { headers: user.headers, data: announcementBody(mosque.id) }),
      );
      await expectForbidden(
        await request.post(PUBLISHER_ANNOUNCEMENTS, { headers: user.headers, data: announcementBody(mosque.id) }),
      );
      await expectConflict(
        await request.post(`${ADMIN_PUBLISHERS}/${publisherId}/invitation`, { headers: admin.headers }),
        'the publisher is revoked',
      );
      await expectConflict(
        await request.post(`${ADMIN_PUBLISHERS}/${publisherId}/trust`, { headers: admin.headers }),
        NOT_ACTIVE,
      );
      expect((await announcementRow(db, announcementId)).status, 'its announcements stay published (M2-18)').toBe(
        'PUBLISHED',
      );
    });

    await test.step('audit_log holds who did what, with the names of the fields and never a value', async () => {
      const userAccount = await portal.me(user);

      const rows = await auditRows(db, publisherId);

      expect(rows.map(({ action, actor_kind, actor_id }) => ({ action, actor_kind, actor_id }))).toEqual([
        { action: 'PUBLISHER_CREATED', actor_kind: 'ACCOUNT', actor_id: adminAccount.id },
        { action: 'PUBLISHER_LINKED', actor_kind: 'ACCOUNT', actor_id: userAccount.id },
        { action: 'PUBLISHER_TEST_ANNOUNCEMENT', actor_kind: 'PUBLISHER', actor_id: publisherId },
        { action: 'PUBLISHER_TRUSTED', actor_kind: 'ACCOUNT', actor_id: adminAccount.id },
        { action: 'PUBLISHER_REVOKED', actor_kind: 'ACCOUNT', actor_id: adminAccount.id },
        { action: 'PUBLISHER_PURGED', actor_kind: 'ACCOUNT', actor_id: adminAccount.id },
      ]);
      expect(rows.find((row) => row.action === 'PUBLISHER_LINKED')?.changed_fields).toEqual(['account_id']);
      expect(rows.find((row) => row.action === 'PUBLISHER_CREATED')?.changed_fields).toEqual(
        expect.arrayContaining(['reference_name', 'reference_phone', 'invitation_code_hash']),
      );
      for (const row of rows) {
        for (const value of [reference.referenceName, reference.referencePhone, code, code.replaceAll('-', '')]) {
          expect(row.text, `${row.action} holds no value`).not.toContain(value);
        }
      }
      expect((await auditRows(db, announcementId)).map(({ action, actor_kind }) => ({ action, actor_kind }))).toEqual([
        { action: 'ANNOUNCEMENT_PUBLISHED', actor_kind: 'PUBLISHER' },
      ]);
    });
  });

  test('D2 creates a publisher of a funeral home, its phone and verification number written as people write them', async ({
    portal,
  }) => {
    const admin = await portal.admin();
    const funeralHome = await portal.funeralHome();

    const bce = await portal.createPublisher(admin, funeralHome.id, {
      referencePhone: '+32001 23.45.67',
      verificationNumber: 'BE 0123.456.789',
    });
    const spaced = await portal.createPublisher(admin, funeralHome.id, { verificationNumber: '0123 456 789' });

    expect(bce.publisher).toMatchObject({
      organization: { id: funeralHome.id, type: 'FUNERAL_HOME', name: funeralHome.name },
      referencePhone: '+32001234567',
      verificationKind: 'BCE',
      verificationNumber: '0123456789',
    });
    expect(spaced.publisher.verificationNumber).toBe('0123456789');
  });

  test('D2 refuses an invalid publisher with every error at once, never quoting a value', async ({
    request,
    portal,
    db,
  }) => {
    const admin = await portal.admin();
    const mosque = await portal.mosque();
    const cases: { name: string; body: Record<string, unknown>; errors: { parameter: string; message: string }[] }[] = [
      {
        name: 'an empty body',
        body: {},
        errors: [
          'organizationId',
          'referenceName',
          'referencePhone',
          'verificationMethod',
          'verificationKind',
          'verificationNumber',
        ].map((parameter) => ({ parameter, message: 'is required' })),
      },
      {
        name: 'a value of the wrong form in each field, and an unknown property',
        body: publisherBody(mosque.id, {
          referenceName: 'F',
          referencePhone: 'Fictif téléphone',
          verificationMethod: 'EMAIL',
          verificationKind: 'NISS',
          verificationNumber: 'Fictif Nom',
          comment: 'Fictif Commentaire',
        }),
        errors: [
          { parameter: 'comment', message: 'unknown property' },
          { parameter: 'referenceName', message: 'must be 2 to 100 characters' },
          { parameter: 'referencePhone', message: 'must be an E.164 number' },
          { parameter: 'verificationMethod', message: 'must be one of PHONE_CALL, DOCUMENT, IN_PERSON' },
          { parameter: 'verificationKind', message: 'must be one of BCE, MONITEUR' },
          {
            parameter: 'verificationNumber',
            message: 'must be a 10-digit BCE number or Moniteur belge numac',
          },
        ],
      },
      {
        name: 'a reference name with a control character, and a number of 9 digits',
        body: publisherBody(mosque.id, { referenceName: 'Fictif\u0000Référent', verificationNumber: '012345678' }),
        errors: [
          { parameter: 'referenceName', message: 'must not contain control characters' },
          {
            parameter: 'verificationNumber',
            message: 'must be a 10-digit BCE number or Moniteur belge numac',
          },
        ],
      },
      {
        name: 'a number of 11 digits, the form of a national register number',
        body: publisherBody(mosque.id, { verificationNumber: '01234567890' }),
        errors: [
          {
            parameter: 'verificationNumber',
            message: 'must be a 10-digit BCE number or Moniteur belge numac',
          },
        ],
      },
    ];

    for (const { name, body, errors } of cases) {
      await test.step(name, async () => {
        const response = await request.post(ADMIN_PUBLISHERS, { headers: admin.headers, data: body });

        const problem = await expectInvalidParameters(
          response,
          errors.map((error) => error.parameter),
        );
        expect(problem.errors).toEqual(errors);
        const text = await response.text();
        const sent = [body.referenceName, body.referencePhone, body.verificationNumber, body.comment, 'EMAIL', 'NISS'];
        for (const value of sent.filter((value): value is string => typeof value === 'string' && value.length > 1)) {
          expect(text, 'no value received is quoted').not.toContain(value);
        }
      });
    }
    const { rows } = await db.query('select id from publisher where organization_id = $1', [mosque.id]);
    expect(rows, 'nothing written').toEqual([]);
  });

  test('D2 refuses an organization that cannot publish: unknown, withdrawn, or neither a mosque nor a funeral home', async ({
    request,
    portal,
    directory,
  }) => {
    const admin = await portal.admin();
    const organizations = [
      { name: 'unknown', id: unknownId() },
      { name: 'a withdrawn mosque', id: (await portal.mosque('Mosquée Fictive Retirée', true)).id },
      {
        name: 'an intercommunale',
        id: (await directory.organization({ type: 'INTERCOMMUNALE', label: 'Intercommunale Fictive' })).id,
      },
    ];

    for (const { name, id } of organizations) {
      await test.step(name, async () => {
        const response = await request.post(ADMIN_PUBLISHERS, { headers: admin.headers, data: publisherBody(id) });

        const problem = await expectInvalidParameters(response, ['organizationId']);
        expect(problem.errors).toEqual([{ parameter: 'organizationId', message: 'unknown organization' }]);
      });
    }
  });

  test('lists the publishers of an organization, the newest first, page by page, without their codes', async ({
    request,
    portal,
  }) => {
    const admin = await portal.admin();
    const mosque = await portal.mosque();
    const first = await portal.createPublisher(admin, mosque.id);
    const second = await portal.createPublisher(admin, mosque.id);
    const third = await portal.createPublisher(admin, mosque.id);
    const list = (params: Record<string, string | number>) =>
      request.get(ADMIN_PUBLISHERS, { headers: admin.headers, params: { organizationId: mosque.id, ...params } });

    const pageOne = await list({ limit: 2 });
    expect(pageOne.status(), await pageOne.text()).toBe(200);
    const one = (await pageOne.json()) as Page<AdminPublisherView>;
    expect(one.data).toEqual([third.publisher, second.publisher]);
    expect(one.pagination).toEqual({ nextCursor: expect.any(String), hasMore: true });
    const two = (await (
      await list({ limit: 2, cursor: one.pagination.nextCursor ?? '' })
    ).json()) as Page<AdminPublisherView>;

    expect(two).toEqual({ data: [first.publisher], pagination: { nextCursor: null, hasMore: false } });
    const text = (await pageOne.text()) + JSON.stringify(two);
    for (const { invitationCode } of [first, second, third]) expect(text).not.toContain(invitationCode);

    await test.step('refuses a limit out of 1 to 100, and a cursor it did not write', async () => {
      for (const limit of [0, 101]) {
        const problem = await expectInvalidParameters(await list({ limit }), ['limit']);
        expect(problem.errors).toEqual([{ parameter: 'limit', message: 'must be between 1 and 100' }]);
      }
      const problem = await expectInvalidParameters(await list({ cursor: 'not-a-cursor' }), ['cursor']);
      expect(problem.errors).toEqual([{ parameter: 'cursor', message: 'unknown or corrupted cursor' }]);
    });
  });

  test('D2 renews the code of an invitation never used, expired included, and of no row ever linked', async ({
    request,
    portal,
    db,
  }) => {
    const admin = await portal.admin();
    const mosque = await portal.mosque();
    const renew = (id: string) => request.post(`${ADMIN_PUBLISHERS}/${id}/invitation`, { headers: admin.headers });

    await test.step('an expired invitation gets a new code of 72 hours', async () => {
      const expired = await portal.createPublisher(admin, mosque.id);
      await db.query(`update publisher set invitation_expires_at = now() - interval '1 second' where id = $1`, [
        expired.publisher.id,
      ]);
      expect((await portal.publisher(admin, expired.publisher.id)).status).toBe('INVITATION_EXPIRED');

      const response = await renew(expired.publisher.id);

      expect(response.status(), await response.text()).toBe(201);
      const renewed = (await response.json()) as { invitationCode: string; invitationExpiresAt: string };
      expect(renewed.invitationCode).toMatch(INVITATION_CODE);
      const view = await portal.publisher(admin, expired.publisher.id);
      expect(view.status).toBe('INVITED');
      expect(storedMicros(view.invitationExpiresAt ?? '')).toBe(storedMicros(renewed.invitationExpiresAt));
      expect((await publisherRow(db, expired.publisher.id)).invitation_code_hash).toBe(
        sha256Hex(renewed.invitationCode.replaceAll('-', '')),
      );
    });

    await test.step('a linked row: no new code', async () => {
      const linked = await portal.seedPublisher(mosque);

      await expectConflict(await renew(linked.id), 'the publisher is already linked to an account');
    });

    await test.step('a row whose account was deleted: no new code, the team creates a new publisher', async () => {
      const orphan = await portal.seedPublisher(mosque);
      await db.query('delete from account where id = $1', [orphan.accountId]);
      expect((await portal.publisher(admin, orphan.id)).status).toBe('UNLINKED');

      await expectConflict(await renew(orphan.id), 'the publisher was linked to an account that no longer exists');
    });

    await test.step('an unknown publisher', async () => {
      await expectProblem(await renew(unknownId()), { status: 404, type: '/problems/not-found', title: 'Not found' });
    });
  });

  test('E1 confirms only an active publisher', async ({ request, portal, db }) => {
    const admin = await portal.admin();
    const mosque = await portal.mosque();
    const trust = (id: string) => request.post(`${ADMIN_PUBLISHERS}/${id}/trust`, { headers: admin.headers });
    const invited = await portal.createPublisher(admin, mosque.id);
    const expired = await portal.seedPublisher(mosque, { tested: true });
    await db.query(
      `update publisher set verified_at = now() - interval '13 months', expires_at = now() - interval '1 month'
       where id = $1`,
      [expired.id],
    );

    await expectConflict(await trust(invited.publisher.id), NOT_ACTIVE);
    await expectConflict(await trust(expired.id), NOT_ACTIVE);

    expect((await portal.publisher(admin, expired.id)).status).toBe('VERIFICATION_EXPIRED');
  });
});

test.describe('Roles read in the database, at each request (M2-15, section 4; N7; ADR 0003, point 3)', () => {
  test('N7 ignores role claims in the token: 403 on the admin and publisher routes', async ({
    request,
    portal,
    users,
  }) => {
    const mosque = await portal.mosque();
    const claims = { admin: true, is_admin: true, role: 'ADMIN', publisher: mosque.id, organizationId: mosque.id };
    const headers = { authorization: `Bearer ${await users.token({ claims })}` };

    await expectForbidden(await request.get(ADMIN_PUBLISHERS, { headers }));
    await expectForbidden(await request.post(ADMIN_PUBLISHERS, { headers, data: publisherBody(mosque.id) }));
    await expectForbidden(await request.post(TEST_ANNOUNCEMENTS, { headers, data: announcementBody(mosque.id) }));
  });

  test('N7 takes a removed admin role into account at the next request, with the same token', async ({
    request,
    portal,
    db,
  }) => {
    const admin = await portal.admin();
    const list = () => request.get(ADMIN_PUBLISHERS, { headers: admin.headers, params: { limit: 1 } });
    expect((await list()).status()).toBe(200);

    await db.query('update account set is_admin = false where firebase_uid = $1', [admin.uid]);

    await expectForbidden(await list());
    expect((await portal.me(admin)).isAdmin).toBe(false);
  });

  test('N7 opens the publisher routes to an active publisher row only, read at each request', async ({
    request,
    portal,
    db,
  }) => {
    const admin = await portal.admin();
    const mosque = await portal.mosque();
    const testAnnouncement = (publisher: SignedIn) =>
      request.post(TEST_ANNOUNCEMENTS, { headers: publisher.headers, data: announcementBody(mosque.id) });

    await test.step('a revocation by the team', async () => {
      const publisher = await portal.seedPublisher(mosque);
      expect((await testAnnouncement(publisher)).status()).toBe(200);

      const revocation = await request.post(`${ADMIN_PUBLISHERS}/${publisher.id}/revocation`, {
        headers: admin.headers,
      });
      expect(revocation.status(), await revocation.text()).toBe(200);

      await expectForbidden(await testAnnouncement(publisher));
    });

    await test.step('an organization withdrawn from the directory', async () => {
      const withdrawnMosque = await portal.mosque();
      const publisher = await portal.seedPublisher(withdrawnMosque);
      const body = announcementBody(mosque.id, {}, withdrawnMosque.id);
      expect((await request.post(TEST_ANNOUNCEMENTS, { headers: publisher.headers, data: body })).status()).toBe(200);

      await db.query('update organization set withdrawn_at = now() where id = $1', [withdrawnMosque.id]);

      await expectForbidden(await request.post(TEST_ANNOUNCEMENTS, { headers: publisher.headers, data: body }));
    });

    await test.step('a verification past its 12 months', async () => {
      const publisher = await portal.seedPublisher(mosque);
      await db.query(
        `update publisher set verified_at = now() - interval '13 months', expires_at = now() - interval '1 second'
         where id = $1`,
        [publisher.id],
      );

      await expectForbidden(await testAnnouncement(publisher));
      expect((await portal.me(publisher)).publishers).toEqual([]);
    });
  });

  test('N7 refuses the publisher routes to an admin without a publisher row, and the admin routes to a publisher', async ({
    request,
    portal,
  }) => {
    const admin = await portal.admin();
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });

    await expectForbidden(
      await request.post(PUBLISHER_ANNOUNCEMENTS, { headers: admin.headers, data: announcementBody(mosque.id) }),
    );
    await expectForbidden(await request.get(ADMIN_PUBLISHERS, { headers: publisher.headers }));
    await expectForbidden(
      await request.post(`${ADMIN_PUBLISHERS}/${publisher.id}/trust`, { headers: publisher.headers }),
    );
  });

  test('answers 404 to an unknown publisher id, and never says whether it exists to a user without the role', async ({
    request,
    portal,
  }) => {
    const admin = await portal.admin();
    const user = await portal.user();
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque);

    const unknown = await request.get(`${ADMIN_PUBLISHERS}/${unknownId()}`, { headers: admin.headers });
    const problem: Problem = await expectProblem(unknown, {
      status: 404,
      type: '/problems/not-found',
      title: 'Not found',
    });

    expect(problem.detail).toBe('No publisher has this id');
    await expectForbidden(await request.get(`${ADMIN_PUBLISHERS}/${publisher.id}`, { headers: user.headers }));
    await expectForbidden(await request.get(`${ADMIN_PUBLISHERS}/${unknownId()}`, { headers: user.headers }));
  });
});

// Defects found by these tests and reported to the lead. Each test is marked to fail until the backend fixes it: once
// it passes, Playwright reports it, and test.fail() goes.
test.describe('Defects reported with the M2-15 and M2-17 e2e (expected to fail until fixed)', () => {
  test('D-S3-1 writes an instant the same way in every answer, whether just computed or read back', async ({
    request,
    portal,
  }) => {
    test.fail(
      true,
      'D-S3-1: an instant the API has just computed is written with nanoseconds (2026-11-04T22:52:22.966137334Z), the ' +
        'same instant read back from the database with microseconds (2026-11-04T22:52:22.966137Z)',
    );
    const admin = await portal.admin();
    const mosque = await portal.mosque();
    const created = await portal.createPublisher(admin, mosque.id);
    const renewal = await request.post(`${ADMIN_PUBLISHERS}/${created.publisher.id}/invitation`, {
      headers: admin.headers,
    });
    const renewed = (await renewal.json()) as { invitationExpiresAt: string };
    const publisher = await portal.seedPublisher(mosque);
    const tested = await request.post(TEST_ANNOUNCEMENTS, {
      headers: publisher.headers,
      data: announcementBody(mosque.id),
    });
    const { testAnnouncementAt } = (await tested.json()) as { testAnnouncementAt: string };

    // Three instants: all three are written with whole microseconds only once in a billion runs.
    expect(created.invitationExpiresAt, 'the same answer').toBe(created.publisher.invitationExpiresAt);
    expect(renewed.invitationExpiresAt).toBe((await portal.publisher(admin, created.publisher.id)).invitationExpiresAt);
    expect(testAnnouncementAt).toBe((await portal.me(publisher)).publishers[0]?.testAnnouncementAt);
  });
});

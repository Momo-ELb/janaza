import { randomBytes, randomUUID } from 'node:crypto';

import type { APIRequestContext, APIResponse } from '@playwright/test';
import type { Pool } from 'pg';

import { expectInvalidParameters, expectProblem, UUID_V7 } from '../../support/api';
import { E2E_COMMENT_MARKER } from '../../support/db';
import { contentCemetery, type Directory } from '../../support/directory';
import { expect, test } from '../../support/fixtures';
import { REPORTS } from '../../support/report-budget';
import { ISO_UTC_INSTANT } from '../../support/time';

// POST /api/v1/reports (M2-14, B6): an anonymous report on an entry of the directory, in two taps. The comment is free
// text that may hold a name (ADR 0003): every comment of these tests holds a fictitious name and number, and the marker
// E2E-COMMENT-, so that the e2e workflow fails if one ever reaches the logs of the backend or of PostgreSQL (N16).
//
// Rate limits (spec section 4 and amendment of 2026-10-29, point 5): 60 requests a minute in total on the route, invalid
// ones included, and 20 reports an hour per entry. This file sends 36 requests; with problems.spec.ts and
// contract.spec.ts the api project stays under the global limit. The 429 is checked once every other test is done
// (tests/last/report-limit.spec.ts), and the next run waits for the limit to refill (support/report-budget.ts).

interface Report {
  id: string;
  status: string;
  createdAt: string;
}

/** A comment as a family might write one, with a fictitious name and number, and the marker of the log check. */
function comment(): string {
  return `Fictif Testeur, numéro +32 000 00 00 00 (${E2E_COMMENT_MARKER}${randomUUID()})`;
}

function postReport(request: APIRequestContext, body: unknown, headers?: Record<string, string>): Promise<APIResponse> {
  return request.post(REPORTS, { data: body, headers });
}

/** A body sent as is, malformed JSON included. */
function postRaw(request: APIRequestContext, body: string, contentType = 'application/json'): Promise<APIResponse> {
  return request.post(REPORTS, { data: body, headers: { 'content-type': contentType } });
}

async function expectCreated(response: APIResponse): Promise<Report> {
  expect(response.status(), await response.text()).toBe(201);
  expect(response.headers()['content-type']).toBe('application/json');
  expect(response.headers().location, 'no Location: a report is not readable back').toBeUndefined();
  const report = (await response.json()) as Report;
  expect(report, 'the id, status and date only: never the comment').toEqual({
    id: expect.stringMatching(UUID_V7),
    status: 'PENDING',
    createdAt: expect.stringMatching(ISO_UTC_INSTANT),
  });
  return report;
}

interface StoredReport {
  organizationId: string | null;
  cemeteryKey: string | null;
  announcementId: string | null;
  type: string;
  comment: string | null;
  status: string;
  createdAt: Date;
  reviewedAt: Date | null;
  purgedAt: Date | null;
  /** expires_at = created_at + 90 days of 24 hours (ADR 0003, point 7; Duration.ofDays in the backend). */
  expiresIn90Days: boolean;
}

async function storedReport(db: Pool, id: string): Promise<StoredReport | undefined> {
  const { rows } = await db.query<StoredReport>(
    `select organization_id as "organizationId", cemetery_key as "cemeteryKey", announcement_id as "announcementId",
            type, comment, status, created_at as "createdAt", reviewed_at as "reviewedAt", purged_at as "purgedAt",
            expires_at = created_at + interval '2160 hours' as "expiresIn90Days"
     from report where id = $1`,
    [id],
  );
  return rows[0];
}

async function reportCount(db: Pool, cemeteryKey: string): Promise<number> {
  const { rows } = await db.query<{ count: number }>(
    'select count(*)::int as count from report where cemetery_key = $1',
    [cemeteryKey],
  );
  return rows[0]?.count ?? 0;
}

test.describe('POST /api/v1/reports (M2-14, B6)', () => {
  test('records a pending report on an organization and on a cemetery, of each type, comment trimmed', async ({
    request,
    directory,
    db,
  }) => {
    const organization = await directory.organization({ label: 'Mosquée Fictive Signalée' });
    const cemetery = await directory.cemetery({ label: 'Cimetière Fictif Signalé' });
    const text = comment();
    const before = Date.now();

    const onOrganization = await expectCreated(
      await postReport(request, { organizationId: organization.id, type: 'WRONG_CONTACT', comment: `  ${text}\n ` }),
    );
    // A blank comment is stored as null.
    const onCemetery = await expectCreated(
      await postReport(request, { cemeteryKey: cemetery.key, type: 'CLOSED', comment: '   ' }),
    );

    expect(Date.parse(onOrganization.createdAt)).toBeGreaterThanOrEqual(before - 1_000);
    expect(Date.parse(onOrganization.createdAt)).toBeLessThanOrEqual(Date.now() + 1_000);
    expect(await storedReport(db, onOrganization.id)).toEqual({
      organizationId: organization.id,
      cemeteryKey: null,
      announcementId: null,
      type: 'WRONG_CONTACT',
      comment: text,
      status: 'PENDING',
      createdAt: new Date(Date.parse(onOrganization.createdAt)),
      reviewedAt: null,
      purgedAt: null,
      expiresIn90Days: true,
    });
    expect(await storedReport(db, onCemetery.id)).toMatchObject({
      organizationId: null,
      cemeteryKey: cemetery.key,
      type: 'CLOSED',
      comment: null,
      expiresIn90Days: true,
    });

    await test.step('the other types of a directory entry', async () => {
      await expectCreated(await postReport(request, { organizationId: organization.id, type: 'WRONG_INFO' }));
      await expectCreated(await postReport(request, { cemeteryKey: cemetery.key, type: 'OTHER' }));
    });
  });

  test('records a report on a cemetery of the repository, without echoing its comment', async ({
    request,
    directory,
    db,
  }) => {
    // Any of them: 20 reports an hour per entry, and the test cleans its report up but does not refill the limit.
    const cemetery = await contentCemetery(db, { pick: 'any' });
    const text = comment();

    const response = await postReport(request, { cemeteryKey: cemetery.key, type: 'WRONG_INFO', comment: text });
    const report = await expectCreated(response);
    directory.forgetReport(report.id);

    expect(await response.text()).not.toContain(E2E_COMMENT_MARKER);
    expect(await storedReport(db, report.id)).toMatchObject({ cemeteryKey: cemetery.key, comment: text });
  });

  test('counts the 500 characters of a comment in characters, not UTF-16 units', async ({ request, directory, db }) => {
    const cemetery = await directory.cemetery();

    await expectCreated(
      await postReport(request, { cemeteryKey: cemetery.key, type: 'OTHER', comment: '😀'.repeat(500) }),
    );
    await expectInvalidParameters(
      await postReport(request, { cemeteryKey: cemetery.key, type: 'OTHER', comment: '😀'.repeat(501) }),
      ['comment'],
    );

    expect(await reportCount(db, cemetery.key)).toBe(1);
  });

  test('takes an Authorization header for nothing: the route is public and anonymous', async ({
    request,
    directory,
  }) => {
    const cemetery = await directory.cemetery();

    await expectCreated(
      await postReport(request, { cemeteryKey: cemetery.key, type: 'OTHER' }, { authorization: 'Bearer not-a-jwt' }),
    );
  });

  /** The answer to a body without exactly one target. */
  const TARGET = {
    parameter: 'target',
    message: 'exactly one of organizationId, cemeteryKey and announcementShortId is required',
  };
  const TYPES =
    'must be one of WRONG_INFO, CLOSED, WRONG_CONTACT, OTHER, WITHDRAWAL_REQUEST, NAME_WITHOUT_CONSENT, FALSE_ANNOUNCEMENT';
  const NOT_FOR_TARGET = { parameter: 'type', message: 'not a report type for this target' };
  const UNKNOWN_ANNOUNCEMENT = { parameter: 'announcementShortId', message: 'unknown announcement' };
  const NO_COMMENT = { parameter: 'comment', message: 'must be absent for NAME_WITHOUT_CONSENT' };
  /** An unknown property is quoted when its name is a plain identifier of at most 32 characters (amendment, point 4). */
  const PLAIN_NAME_32 = `p${'q'.repeat(31)}`;
  const NAME_33 = 'r'.repeat(33);

  interface Targets {
    organizationId: string;
    cemeteryKey: string;
    withdrawnId: string;
    withdrawnKey: string;
    /** The id of a short link (^[0-9A-Za-z]{10}$): every announcement is unknown until M2-16. */
    shortId: string;
  }

  // Every body holds the comment marker where it may hold a comment, so that the test sees any value quoted back.
  const invalid: {
    name: string;
    body: (targets: Targets) => Record<string, unknown>;
    errors: { parameter: string; message: string }[];
    /** The spec sets no order among these errors (several unknown properties). */
    anyOrder?: boolean;
  }[] = [
    { name: 'no target', body: () => ({ type: 'OTHER', comment: comment() }), errors: [TARGET] },
    {
      name: 'two targets',
      body: ({ organizationId, cemeteryKey }) => ({ organizationId, cemeteryKey, type: 'OTHER', comment: comment() }),
      errors: [TARGET],
    },
    {
      name: 'a type of announcement on a directory entry',
      body: ({ cemeteryKey }) => ({ cemeteryKey, type: 'FALSE_ANNOUNCEMENT', comment: comment() }),
      errors: [NOT_FOR_TARGET],
    },
    {
      name: 'NAME_WITHOUT_CONSENT with a comment, on a directory entry',
      body: ({ cemeteryKey }) => ({ cemeteryKey, type: 'NAME_WITHOUT_CONSENT', comment: comment() }),
      errors: [NO_COMMENT, NOT_FOR_TARGET],
    },
    {
      name: 'unknown properties: a plain name is quoted, any other is reported on body, once',
      body: ({ cemeteryKey }) => ({
        cemeteryKey,
        type: 'OTHER',
        email: `fictif.${E2E_COMMENT_MARKER}@example.invalid`,
        [PLAIN_NAME_32]: 1,
        [`Fictif Testeur ${E2E_COMMENT_MARKER}`]: 'a name written as a key',
        'contact.phone': '+32 000 00 00 00',
        [NAME_33]: 1,
        _private: true,
      }),
      errors: [
        { parameter: 'email', message: 'unknown property' },
        { parameter: PLAIN_NAME_32, message: 'unknown property' },
        { parameter: 'body', message: 'unknown property' },
      ],
      anyOrder: true,
    },
    {
      name: 'announcementId, the field before short links, which is now unknown',
      body: () => ({ announcementId: randomUUID(), type: 'WITHDRAWAL_REQUEST', comment: comment() }),
      errors: [{ parameter: 'announcementId', message: 'unknown property' }, TARGET],
    },
    {
      name: 'an unknown organization',
      body: () => ({ organizationId: randomUUID(), type: 'CLOSED', comment: comment() }),
      errors: [{ parameter: 'organizationId', message: 'unknown organization' }],
    },
    {
      name: 'a withdrawn organization',
      body: ({ withdrawnId }) => ({ organizationId: withdrawnId, type: 'CLOSED', comment: comment() }),
      errors: [{ parameter: 'organizationId', message: 'unknown organization' }],
    },
    {
      name: 'an unknown cemetery',
      body: () => ({ cemeteryKey: 'cimetiere-inconnu-fictif', type: 'CLOSED', comment: comment() }),
      errors: [{ parameter: 'cemeteryKey', message: 'unknown cemetery' }],
    },
    {
      name: 'a withdrawn cemetery',
      body: ({ withdrawnKey }) => ({ cemeteryKey: withdrawnKey, type: 'CLOSED', comment: comment() }),
      errors: [{ parameter: 'cemeteryKey', message: 'unknown cemetery' }],
    },
    {
      name: 'a malformed cemetery key',
      body: () => ({ cemeteryKey: 'Bad_Key', type: 'CLOSED', comment: comment() }),
      errors: [{ parameter: 'cemeteryKey', message: 'invalid value' }],
    },
    {
      name: 'an announcement by its short id (none before M2-16)',
      body: ({ shortId }) => ({ announcementShortId: shortId, type: 'NAME_WITHOUT_CONSENT' }),
      errors: [UNKNOWN_ANNOUNCEMENT],
    },
    {
      name: 'an announcement with a type of directory entry',
      body: ({ shortId }) => ({ announcementShortId: shortId, type: 'CLOSED', comment: comment() }),
      errors: [UNKNOWN_ANNOUNCEMENT, NOT_FOR_TARGET],
    },
    {
      name: 'NAME_WITHOUT_CONSENT with a comment (ADR 0003: it could only repeat the name)',
      body: ({ shortId }) => ({ announcementShortId: shortId, type: 'NAME_WITHOUT_CONSENT', comment: comment() }),
      errors: [NO_COMMENT, UNKNOWN_ANNOUNCEMENT],
    },
    {
      name: 'NAME_WITHOUT_CONSENT with an empty comment',
      body: ({ shortId }) => ({ announcementShortId: shortId, type: 'NAME_WITHOUT_CONSENT', comment: '' }),
      errors: [NO_COMMENT, UNKNOWN_ANNOUNCEMENT],
    },
    {
      name: 'an unknown type, with the other errors of the body',
      body: () => ({ cemeteryKey: 'cimetiere-inconnu-fictif', type: 'SPAM', comment: comment() }),
      errors: [
        { parameter: 'type', message: TYPES },
        { parameter: 'cemeteryKey', message: 'unknown cemetery' },
      ],
    },
    {
      name: 'no type, with the other errors of the body',
      body: ({ organizationId, cemeteryKey }) => ({
        organizationId,
        cemeteryKey,
        comment: comment(),
        email: `fictif.${E2E_COMMENT_MARKER}@example.invalid`,
      }),
      errors: [
        { parameter: 'email', message: 'unknown property' },
        TARGET,
        { parameter: 'type', message: 'is required' },
      ],
    },
    {
      name: 'a null type, with the other errors of the body',
      body: ({ withdrawnId }) => ({
        organizationId: withdrawnId,
        type: null,
        comment: `${comment()} ${'x'.repeat(500)}`,
      }),
      errors: [
        { parameter: 'type', message: 'is required' },
        { parameter: 'comment', message: 'must be at most 500 characters' },
        { parameter: 'organizationId', message: 'unknown organization' },
      ],
    },
    {
      name: 'a comment that holds a NUL character and an unpaired surrogate',
      body: ({ cemeteryKey }) => ({ cemeteryKey, type: 'OTHER', comment: `${comment()}\u0000 \ud800` }),
      errors: [
        { parameter: 'comment', message: 'must not contain NUL characters' },
        { parameter: 'comment', message: 'must be valid Unicode text (unpaired surrogate)' },
      ],
    },
    {
      name: 'a comment that is not a string',
      body: ({ cemeteryKey }) => ({ cemeteryKey, type: 'OTHER', comment: 42 }),
      errors: [{ parameter: 'comment', message: 'invalid value' }],
    },
    {
      // D-S3-2 of the sprint 3 e2e run: a field of the wrong JSON type no longer hides the other errors of the body.
      name: 'targets and a comment of the wrong JSON type, with the other errors of the body',
      body: ({ shortId }) => ({
        organizationId: 42,
        announcementShortId: [shortId],
        type: 'SPAM',
        comment: { text: comment() },
      }),
      errors: [
        TARGET,
        { parameter: 'organizationId', message: 'invalid value' },
        { parameter: 'announcementShortId', message: 'invalid value' },
        { parameter: 'type', message: TYPES },
        { parameter: 'comment', message: 'invalid value' },
      ],
    },
    {
      name: 'a cemetery key of the wrong JSON type, with the other errors of the body',
      body: () => ({ cemeteryKey: true, type: 'OTHER', comment: `${comment()} ${'x'.repeat(500)}`, email: 'x' }),
      errors: [
        { parameter: 'email', message: 'unknown property' },
        { parameter: 'cemeteryKey', message: 'invalid value' },
        { parameter: 'comment', message: 'must be at most 500 characters' },
      ],
    },
    {
      name: 'several independent errors',
      body: ({ organizationId }) => ({
        organizationId,
        cemeteryKey: 'Bad_Key',
        type: 'CLOSED',
        comment: comment(),
        email: `fictif.${E2E_COMMENT_MARKER}@example.invalid`,
      }),
      errors: [
        { parameter: 'email', message: 'unknown property' },
        TARGET,
        { parameter: 'cemeteryKey', message: 'invalid value' },
      ],
    },
  ];

  /** The entries of a test, and the id of a short link (10 letters and digits, "Fictif" for the log check). */
  async function targets(directory: Directory): Promise<Targets> {
    const organization = await directory.organization({ label: 'Mosquée Fictive' });
    const cemetery = await directory.cemetery();
    const withdrawn = await directory.organization({ label: 'Mosquée Fictive Retirée', withdrawn: true });
    const withdrawnCemetery = await directory.cemetery({ label: 'Cimetière Fictif Retiré', withdrawn: true });
    return {
      organizationId: organization.id,
      cemeteryKey: cemetery.key,
      withdrawnId: withdrawn.id,
      withdrawnKey: withdrawnCemetery.key,
      shortId: `Fictif${randomBytes(2).toString('hex')}`,
    };
  }

  /** Nothing the request held is in the answer: no comment, key, property name or short id (ADR 0003, point 1). */
  async function expectNothingQuoted(response: APIResponse, sent: Targets): Promise<void> {
    const text = await response.text();
    for (const value of [E2E_COMMENT_MARKER, 'Bad_Key', 'Fictif', NAME_33, 'contact.phone', sent.shortId]) {
      expect(text, `no value received is quoted (${value})`).not.toContain(value);
    }
  }

  /** The errors as listed, or sorted by parameter when their order is free. */
  const ordered = (errors: { parameter: string; message: string }[] | undefined, anyOrder = false) =>
    anyOrder ? [...(errors ?? [])].sort((a, b) => a.parameter.localeCompare(b.parameter)) : errors;

  for (const { name, body, errors, anyOrder } of invalid) {
    test(`refuses ${name} with invalid-parameter, without quoting a value`, async ({ request, directory, db }) => {
      const sent = await targets(directory);

      const response = await postReport(request, body(sent));

      const problem = await expectProblem(response, {
        status: 400,
        type: '/problems/invalid-parameter',
        title: 'Invalid parameter',
      });
      expect(ordered(problem.errors, anyOrder)).toEqual(ordered(errors, anyOrder));
      expect(problem.detail, 'the errors, in the order of errors').toBe(
        (problem.errors ?? []).map((error) => `${error.parameter}: ${error.message}`).join('; '),
      );
      await expectNothingQuoted(response, sent);
      expect(await reportCount(db, sent.cemeteryKey)).toBe(0);
    });
  }

  // M2-14 amendment of 2026-10-29, point 6, as delivered: "type absent, inconnu ou d'un mauvais type JSON est signalé
  // avec toutes les autres erreurs, dans un seul 400".
  test('refuses a type of the wrong JSON type with the other errors of the body, in one problem', async ({
    request,
    directory,
  }) => {
    const sent = await targets(directory);

    for (const type of [42, ['OTHER']]) {
      await test.step(`type: ${JSON.stringify(type)}`, async () => {
        const response = await postReport(request, {
          cemeteryKey: 'Bad_Key',
          type,
          comment: comment(),
          email: `fictif.${E2E_COMMENT_MARKER}@example.invalid`,
        });

        const problem = await expectProblem(response, {
          status: 400,
          type: '/problems/invalid-parameter',
          title: 'Invalid parameter',
        });
        expect(
          problem.errors?.map((error) => error.parameter).sort(),
          'the type and every other error of the body',
        ).toEqual(['cemeteryKey', 'email', 'type']);
        await expectNothingQuoted(response, sent);
      });
    }
  });

  test('refuses malformed JSON on body', async ({ request }) => {
    for (const raw of ['{"type":', '[]', 'null', `"${comment()}"`]) {
      await test.step(raw.length > 20 ? 'a JSON string' : raw, async () => {
        const response = await postRaw(request, raw);

        const problem = await expectInvalidParameters(response, ['body']);
        expect(problem.errors).toEqual([{ parameter: 'body', message: 'must be a well-formed JSON object' }]);
        expect(await response.text()).not.toContain(E2E_COMMENT_MARKER);
      });
    }
  });

  test('refuses a body of more than 4 096 bytes with content-too-large (413)', async ({ request, directory, db }) => {
    const cemetery = await directory.cemetery();
    const body = { cemeteryKey: cemetery.key, type: 'OTHER', comment: `${comment()} ${'x'.repeat(5_000)}` };

    const response = await postReport(request, body);

    await expectProblem(response, { status: 413, type: '/problems/content-too-large', title: 'Content too large' });
    expect(await response.text()).not.toContain(E2E_COMMENT_MARKER);
    expect(await reportCount(db, cemetery.key)).toBe(0);
  });

  // 415 (a body that is not JSON) and 405 on this route: problems.spec.ts. 429: tests/last/report-limit.spec.ts, once
  // every other test of the run is done, since it spends the global limit. The 429 per entry (21 reports in an hour) is
  // left to the backend tests, whose clock is fixed (spec section 7): 21 requests would take a third of the global
  // limit that the whole run shares.

  test('stores nothing about the sender: the report table has the columns of V6 only (M2-14, section 5)', async ({
    db,
  }) => {
    const { rows } = await db.query<{ name: string }>(
      `select column_name as name from information_schema.columns
       where table_schema = 'public' and table_name = 'report' order by ordinal_position`,
    );

    expect(rows.map((row) => row.name)).toEqual([
      'id',
      'organization_id',
      'cemetery_key',
      'announcement_id',
      'type',
      'comment',
      'status',
      'created_at',
      'reviewed_at',
      'expires_at',
      'purged_at',
    ]);
  });
});

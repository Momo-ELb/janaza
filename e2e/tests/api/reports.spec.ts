import { randomUUID } from 'node:crypto';

import type { APIRequestContext, APIResponse } from '@playwright/test';
import type { Pool } from 'pg';

import { expectInvalidParameters, expectProblem, PROBLEM_JSON, UUID_V7 } from '../../support/api';
import { E2E_COMMENT_MARKER } from '../../support/db';
import { contentCemetery } from '../../support/directory';
import { expect, test } from '../../support/fixtures';
import { recordReportsSent } from '../../support/report-budget';
import { ISO_UTC_INSTANT } from '../../support/time';

// POST /api/v1/reports (M2-14, B6): an anonymous report on an entry of the directory, in two taps. The comment is free
// text that may hold a name (ADR 0003): every comment of these tests holds a fictitious name and number, and the marker
// E2E-COMMENT-, so that the e2e workflow fails if one ever reaches the logs of the backend or of PostgreSQL (N16).
//
// Rate limits (spec section 4): 60 reports a minute in total, counted on the requests that reach the service, and 20 an
// hour per entry. The tests of a run stay under the global limit (about 45 requests, 22 of them for the 429 test); the
// next run waits for it to refill (support/report-budget.ts).

const REPORTS = '/api/v1/reports';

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
  test.afterAll(() => {
    recordReportsSent();
  });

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

  const invalid: {
    name: string;
    body: (ids: { organizationId: string; cemeteryKey: string; withdrawnId: string; withdrawnKey: string }) => object;
    errors: { parameter: string; message: string }[];
  }[] = [
    {
      name: 'no target',
      body: () => ({ type: 'OTHER' }),
      errors: [
        { parameter: 'target', message: 'exactly one of organizationId, cemeteryKey and announcementId is required' },
      ],
    },
    {
      name: 'two targets',
      body: ({ organizationId, cemeteryKey }) => ({ organizationId, cemeteryKey, type: 'OTHER' }),
      errors: [
        { parameter: 'target', message: 'exactly one of organizationId, cemeteryKey and announcementId is required' },
      ],
    },
    {
      name: 'a type of announcement on a directory entry',
      body: ({ cemeteryKey }) => ({ cemeteryKey, type: 'NAME_WITHOUT_CONSENT' }),
      errors: [{ parameter: 'type', message: 'not a report type for this target' }],
    },
    {
      name: 'an unknown property (email)',
      body: ({ cemeteryKey }) => ({
        cemeteryKey,
        type: 'OTHER',
        email: `fictif.${E2E_COMMENT_MARKER}@example.invalid`,
      }),
      errors: [{ parameter: 'email', message: 'unknown property' }],
    },
    {
      name: 'an unknown organization',
      body: () => ({ organizationId: randomUUID(), type: 'CLOSED' }),
      errors: [{ parameter: 'organizationId', message: 'unknown organization' }],
    },
    {
      name: 'a withdrawn organization',
      body: ({ withdrawnId }) => ({ organizationId: withdrawnId, type: 'CLOSED' }),
      errors: [{ parameter: 'organizationId', message: 'unknown organization' }],
    },
    {
      name: 'an unknown cemetery',
      body: () => ({ cemeteryKey: 'cimetiere-inconnu-fictif', type: 'CLOSED' }),
      errors: [{ parameter: 'cemeteryKey', message: 'unknown cemetery' }],
    },
    {
      name: 'a withdrawn cemetery',
      body: ({ withdrawnKey }) => ({ cemeteryKey: withdrawnKey, type: 'CLOSED' }),
      errors: [{ parameter: 'cemeteryKey', message: 'unknown cemetery' }],
    },
    {
      name: 'a malformed cemetery key',
      body: () => ({ cemeteryKey: 'Bad_Key', type: 'CLOSED' }),
      errors: [{ parameter: 'cemeteryKey', message: 'invalid value' }],
    },
    {
      name: 'an announcement (none before M2-16)',
      body: () => ({ announcementId: randomUUID(), type: 'NAME_WITHOUT_CONSENT' }),
      errors: [{ parameter: 'announcementId', message: 'unknown announcement' }],
    },
    {
      name: 'an announcement with a type of directory entry',
      body: () => ({ announcementId: randomUUID(), type: 'CLOSED' }),
      errors: [
        { parameter: 'announcementId', message: 'unknown announcement' },
        { parameter: 'type', message: 'not a report type for this target' },
      ],
    },
    {
      name: 'an unknown type',
      body: ({ cemeteryKey }) => ({ cemeteryKey, type: 'SPAM' }),
      errors: [
        {
          parameter: 'type',
          message:
            'must be one of WRONG_INFO, CLOSED, WRONG_CONTACT, OTHER, WITHDRAWAL_REQUEST, NAME_WITHOUT_CONSENT, FALSE_ANNOUNCEMENT',
        },
      ],
    },
    {
      name: 'a comment that holds a NUL character',
      body: ({ cemeteryKey }) => ({ cemeteryKey, type: 'OTHER', comment: `${comment()}\u0000` }),
      errors: [{ parameter: 'comment', message: 'must not contain NUL characters' }],
    },
    {
      name: 'a comment that holds an unpaired surrogate',
      body: ({ cemeteryKey }) => ({ cemeteryKey, type: 'OTHER', comment: `${comment()}\ud800` }),
      errors: [{ parameter: 'comment', message: 'must be valid Unicode text (unpaired surrogate)' }],
    },
    {
      name: 'a comment that is not a string',
      body: ({ cemeteryKey }) => ({ cemeteryKey, type: 'OTHER', comment: 42 }),
      errors: [{ parameter: 'comment', message: 'invalid value' }],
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
        { parameter: 'target', message: 'exactly one of organizationId, cemeteryKey and announcementId is required' },
        { parameter: 'cemeteryKey', message: 'invalid value' },
      ],
    },
  ];

  for (const { name, body, errors } of invalid) {
    test(`refuses ${name} with invalid-parameter, without echoing a value`, async ({ request, directory, db }) => {
      const organization = await directory.organization({ label: 'Mosquée Fictive' });
      const cemetery = await directory.cemetery();
      const withdrawn = await directory.organization({ label: 'Mosquée Fictive Retirée', withdrawn: true });
      const withdrawnCemetery = await directory.cemetery({ label: 'Cimetière Fictif Retiré', withdrawn: true });
      const sent = {
        comment: comment(),
        ...body({
          organizationId: organization.id,
          cemeteryKey: cemetery.key,
          withdrawnId: withdrawn.id,
          withdrawnKey: withdrawnCemetery.key,
        }),
      };

      const response = await postReport(request, sent);

      const problem = await expectInvalidParameters(
        response,
        errors.map((error) => error.parameter),
      );
      expect(problem.errors).toEqual(errors);
      expect(await response.text(), 'no value received is quoted').not.toContain(E2E_COMMENT_MARKER);
      expect(await response.text()).not.toContain('Bad_Key');
      expect(await reportCount(db, cemetery.key)).toBe(0);
    });
  }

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

  test('refuses a body that is not JSON with unsupported-media-type (415)', async ({ request }) => {
    const response = await postRaw(request, comment(), 'text/plain');

    expect(response.status()).toBe(415);
    expect(response.headers()).toMatchObject({ 'content-type': PROBLEM_JSON, accept: 'application/json' });
    expect(await response.json()).toEqual({
      type: '/problems/unsupported-media-type',
      title: 'Unsupported media type',
      status: 415,
      detail: 'The request body must be application/json',
      instance: REPORTS,
    });
  });

  // The spec leaves the 429 to the backend tests (section 7): this one spends 22 of the 60 reports a minute of the
  // global limit, on entries of its own, so that the other tests of the run still pass.
  test('answers too-many-requests with Retry-After from the 21st report in an hour on the same entry', async ({
    request,
    directory,
    db,
  }) => {
    const cemetery = await directory.cemetery({ label: 'Cimetière Fictif Très Signalé' });
    const other = await directory.cemetery({ label: 'Cimetière Fictif Autre' });

    for (let index = 1; index <= 20; index++) {
      await expectCreated(await postReport(request, { cemeteryKey: cemetery.key, type: 'OTHER' }));
    }
    const response = await postReport(request, { cemeteryKey: cemetery.key, type: 'OTHER', comment: comment() });

    const problem = await expectProblem(response, {
      status: 429,
      type: '/problems/too-many-requests',
      title: 'Too many requests',
    });
    const retryAfter = response.headers()['retry-after'] ?? '';
    expect(retryAfter, 'Retry-After in whole seconds').toMatch(/^\d+$/);
    // 20 reports an hour: a new one every 3 minutes.
    expect(Number(retryAfter)).toBeGreaterThanOrEqual(1);
    expect(Number(retryAfter)).toBeLessThanOrEqual(180);
    expect(JSON.stringify(problem)).not.toContain(cemetery.key);
    expect(await response.text()).not.toContain(E2E_COMMENT_MARKER);
    expect(await reportCount(db, cemetery.key), 'the refused report is not stored').toBe(20);

    await test.step('another entry is not limited', async () => {
      await expectCreated(await postReport(request, { cemeteryKey: other.key, type: 'OTHER' }));
    });
  });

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

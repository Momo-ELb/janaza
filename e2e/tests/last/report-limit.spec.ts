import type { APIRequestContext, APIResponse } from '@playwright/test';
import type { Pool } from 'pg';

import { expectProblem } from '../../support/api';
import { CEMETERIES } from '../../support/content-api';
import { E2E_COMMENT_MARKER } from '../../support/db';
import { expect, test } from '../../support/fixtures';
import { REPORTS } from '../../support/report-budget';

// The global limit of the report route (M2-14 spec, section 4, and amendment of 2026-10-29, point 5): 60 requests a
// minute in total, whatever they hold. A flood of broken requests (malformed JSON, an unknown type, a body too large or
// not JSON, another method) stops at the limit too, before it costs anything else.
//
// The limit is a token bucket in the backend's memory, on its injected clock, shared by the whole run: this test spends
// what is left of it. It runs in the last project, once every other test of the run is done, the time project included,
// which has set the clock back to the real time (playwright.config.ts). The next run waits for the bucket to refill
// (support/run-lock.ts). It never waits itself.

/** The bucket holds 60 tokens and gets one back each second: the drain ends long before this many requests. */
const MAX_REQUESTS = 200;
const GLOBAL_LIMIT = 60;

interface Kind {
  name: string;
  status: number;
  send: (request: APIRequestContext) => Promise<APIResponse>;
}

/** Requests of each kind that does not reach the service: the limit must count them all the same. */
const INVALID: Kind[] = [
  { name: 'GET (405)', status: 405, send: (request) => request.get(REPORTS) },
  {
    name: 'a body of 5 KB (413)',
    status: 413,
    send: (request) => request.post(REPORTS, { data: { type: 'OTHER', comment: 'x'.repeat(5_000) } }),
  },
  {
    name: 'a body in text/plain (415)',
    status: 415,
    send: (request) => request.post(REPORTS, { data: 'type=OTHER', headers: { 'content-type': 'text/plain' } }),
  },
  {
    name: 'malformed JSON (400)',
    status: 400,
    send: (request) => request.post(REPORTS, { data: '{"type":', headers: { 'content-type': 'application/json' } }),
  },
  {
    name: 'an unknown type and no target (400)',
    status: 400,
    send: (request) => request.post(REPORTS, { data: { type: 'SPAM' } }),
  },
];

/** The 429 of the global limit, with Retry-After; `what` names the requests that should have got it. */
async function expectTooManyRequests(response: APIResponse | undefined, what: string): Promise<void> {
  expect(response, `${what}: 429`).toBeDefined();
  if (response === undefined) return;
  const problem = await expectProblem(response, {
    status: 429,
    type: '/problems/too-many-requests',
    title: 'Too many requests',
  });
  expect(problem.detail).toBe('Too many reports received, retry later');
  expect(problem.instance).toBe(REPORTS);
  const retryAfter = response.headers()['retry-after'] ?? '';
  expect(retryAfter, 'Retry-After in whole seconds').toMatch(/^\d+$/);
  expect(Number(retryAfter)).toBeGreaterThanOrEqual(1);
  expect(Number(retryAfter)).toBeLessThanOrEqual(60);
}

interface Answered {
  kind: string;
  expected: number;
  status: number;
}

/**
 * Sends the requests of `kinds` in turn until one is answered 429, `max` requests at most: that answer, and the status of
 * the others.
 */
async function sendUntilLimited(
  request: APIRequestContext,
  kinds: Kind[],
  max: number,
): Promise<{ limited: APIResponse | undefined; answered: Answered[] }> {
  const answered: Answered[] = [];
  for (let index = 0; index < max; index++) {
    const kind = kinds[index % kinds.length];
    if (kind === undefined) throw new Error('no kind of request to send');
    const response = await kind.send(request);
    if (response.status() === 429) return { limited: response, answered };
    answered.push({ kind: kind.name, expected: kind.status, status: response.status() });
  }
  return { limited: undefined, answered };
}

async function reportCount(db: Pool, cemeteryKey: string): Promise<number> {
  const { rows } = await db.query<{ count: number }>(
    'select count(*)::int as count from report where cemetery_key = $1',
    [cemeteryKey],
  );
  return rows[0]?.count ?? 0;
}

test.describe('Global limit of /api/v1/reports (M2-14, amendment of 2026-10-29, point 5)', () => {
  test('counts every request on the route, invalid ones included, then answers 429 with Retry-After to each kind', async ({
    request,
    directory,
    db,
  }) => {
    const cemetery = await directory.cemetery({ label: 'Cimetière Fictif Limité' });
    const valid: Kind = {
      name: 'a valid report (201)',
      status: 201,
      send: (client) =>
        client.post(REPORTS, {
          data: { cemeteryKey: cemetery.key, type: 'OTHER', comment: `Fictif Testeur (${E2E_COMMENT_MARKER}limite)` },
        }),
    };

    await test.step('invalid requests alone spend the limit', async () => {
      const started = Date.now();

      const { limited, answered } = await sendUntilLimited(request, INVALID, MAX_REQUESTS);

      await expectTooManyRequests(limited, `${MAX_REQUESTS} invalid requests, which count against the limit`);
      expect(
        answered.filter((answer) => answer.status !== answer.expected),
        'each kind answered as usual until the limit',
      ).toEqual([]);
      // What was left of the 60 tokens, and those the bucket got back meanwhile: never more.
      expect(answered.length).toBeLessThanOrEqual(GLOBAL_LIMIT + Math.ceil((Date.now() - started) / 1_000));
    });

    await test.step('then each kind of request gets 429 before anything reads it, a valid report too', async () => {
      const answered: Answered[] = [];
      for (const kind of [valid, ...INVALID]) {
        // The bucket gets a token back each second: one request may take it, the next one is limited.
        const attempts = await sendUntilLimited(request, [kind], 3);

        await expectTooManyRequests(attempts.limited, `3 requests of ${kind.name}`);
        answered.push(...attempts.answered);
      }

      expect(answered.filter((answer) => answer.status !== answer.expected)).toEqual([]);
      expect(await reportCount(db, cemetery.key), 'a report refused with 429 is not stored').toBe(
        answered.filter((answer) => answer.status === 201).length,
      );
    });

    await test.step('the other routes are not limited', async () => {
      const response = await request.get(`${CEMETERIES}/${cemetery.key}`, { params: { lang: 'FR' } });

      expect(response.status(), await response.text()).toBe(200);
    });
  });
});

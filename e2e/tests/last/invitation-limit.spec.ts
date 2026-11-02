import type { APIResponse } from '@playwright/test';

import { expectProblem } from '../../support/api';
import type { SeededOrganization } from '../../support/directory';
import { expect, test } from '../../support/fixtures';
import {
  type AdminPublisherView,
  INVITATION,
  type Portal,
  type SignedIn,
  unknownInvitationCode,
} from '../../support/publishers';

// The global limit of the invitation route (M2-15 spec, section 2.1): 30 attempts a minute in total, whatever account
// sends them, on top of the 5 per account in 15 minutes (whose 429 contract.spec.ts checks). It stops a search of the
// codes spread over many accounts.
//
// The limit is a token bucket in the backend's memory, on its injected clock, shared by the whole run: this test spends
// what is left of it. It runs in the last project, once every other test of the run is done, the time project included,
// which has set the clock back to the real time (playwright.config.ts). The next run waits for the bucket to refill
// (support/run-lock.ts). It never waits itself.

/** Each account stays below its own limit of 5, so that the 429 can only be the global one. */
const ATTEMPTS_PER_ACCOUNT = 4;
/** The bucket holds 30 tokens and gets one back every 2 seconds: the drain ends long before this many accounts. */
const MAX_ACCOUNTS = 25;
const GLOBAL_LIMIT = 30;

interface Drained {
  limited: APIResponse | undefined;
  /** The status of every attempt answered before the 429. */
  statuses: number[];
  /** How many attempts the account that got the 429 had made before it. */
  attemptsOfThatAccount: number;
}

/** Fresh accounts try unknown codes, 4 each, until one gets 429. */
async function drain(portal: Portal): Promise<Drained> {
  const statuses: number[] = [];
  for (let account = 0; account < MAX_ACCOUNTS; account++) {
    const user = await portal.user();
    for (let attempt = 0; attempt < ATTEMPTS_PER_ACCOUNT; attempt++) {
      const response = await portal.redeem(user, unknownInvitationCode());
      if (response.status() === 429) return { limited: response, statuses, attemptsOfThatAccount: attempt };
      statuses.push(response.status());
    }
  }
  return { limited: undefined, statuses, attemptsOfThatAccount: 0 };
}

interface Refused {
  response: APIResponse;
  user: SignedIn;
  publisher: AdminPublisherView;
}

const TRIES = 5;

/**
 * A valid code, typed by an account that never tried one, once the global bucket is empty. The bucket gets a token back
 * every 2 seconds: when the code still gets through (200), the attempt took that token, and the test tries again with a
 * new publisher.
 */
async function validCodeWhileLimited(portal: Portal, admin: SignedIn, mosque: SeededOrganization): Promise<Refused> {
  for (let attempt = 0; attempt < TRIES; attempt++) {
    const created = await portal.createPublisher(admin, mosque.id);
    await drain(portal);
    const user = await portal.user();
    const response = await portal.redeem(user, created.invitationCode);
    if (response.status() === 429) return { response, user, publisher: created.publisher };
    expect(response.status(), 'a valid code gets through or is limited').toBe(200);
  }
  throw new Error(`A valid code got through the global limit ${TRIES} times in a row`);
}

/** The 429 of the invitation route, with Retry-After in whole seconds. */
async function expectTooManyAttempts(response: APIResponse | undefined): Promise<void> {
  expect(response, '429 once the global limit is spent').toBeDefined();
  if (response === undefined) return;
  const problem = await expectProblem(response, {
    status: 429,
    type: '/problems/too-many-requests',
    title: 'Too many requests',
  });
  expect(problem.detail).toBe('Too many invitation codes tried, retry later');
  expect(problem.instance).toBe(INVITATION);
  const retryAfter = response.headers()['retry-after'] ?? '';
  expect(retryAfter, 'Retry-After in whole seconds').toMatch(/^\d+$/);
  expect(Number(retryAfter)).toBeGreaterThanOrEqual(1);
  expect(Number(retryAfter)).toBeLessThanOrEqual(60);
}

test.describe('Global limit of POST /api/v1/me/invitation (M2-15, section 2.1; D2)', () => {
  test('D2 counts the attempts of every account together, then refuses a valid code too, with Retry-After', async ({
    portal,
  }) => {
    const admin = await portal.admin();
    const mosque = await portal.mosque();

    await test.step('accounts that each stay below their own limit spend the global one', async () => {
      const started = Date.now();

      const { limited, statuses, attemptsOfThatAccount } = await drain(portal);

      await expectTooManyAttempts(limited);
      expect(attemptsOfThatAccount, 'that account is below its own limit of 5').toBeLessThan(5);
      expect(statuses.filter((status) => status !== 400)).toEqual([]);
      // What was left of the 30 tokens, and those the bucket got back meanwhile: never more.
      expect(statuses.length).toBeLessThanOrEqual(GLOBAL_LIMIT + Math.ceil((Date.now() - started) / 2_000));
    });

    await test.step('a valid code of an account that never tried one is refused, and links nothing', async () => {
      const { response, user, publisher } = await validCodeWhileLimited(portal, admin, mosque);

      await expectTooManyAttempts(response);
      expect(await portal.publisher(admin, publisher.id)).toMatchObject({ status: 'INVITED', linked: false });
      expect((await portal.me(user)).publishers).toEqual([]);
    });
  });
});

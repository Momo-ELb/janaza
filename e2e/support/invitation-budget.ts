import { randomUUID } from 'node:crypto';
import { readFileSync, renameSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';

import type { APIRequestContext } from '@playwright/test';

import { baseURL } from './env';

// The backend accepts 30 attempts a minute in total on POST /api/v1/me/invitation, whatever they hold, and 5 per account
// in 15 minutes (M2-15 spec, section 2.1). InvitationRateLimiter keeps its buckets in memory: the global one holds 30
// tokens and gets one back every 2 seconds, on the backend's clock.
//
// A run of the api project lasts about ten seconds and sends about 20 attempts (contract.spec.ts, me.spec.ts,
// admin-publishers.spec.ts): within a run, that leaves room for every one of them, as long as the tests that only need a
// publisher, not the invitation itself, link it in SQL (support/publishers.ts, seedPublisher). The 429 of the global
// limit is checked last (tests/last/invitation-limit.spec.ts): it spends what is left of the minute.
// A run that starts less than a minute after the last attempt would find the bucket partly spent, and its invitation
// tests would get 429. So every request the tests send to the route records when it was answered (recordingInvitations,
// on the request fixture), and global setup (support/run-lock.ts) waits for the rest of that minute before the next run
// starts. In CI each job starts a new backend, and no file exists: nothing waits.

/** The route that links an account to a publisher by its invitation code. */
export const INVITATION = '/api/v1/me/invitation';

/** One file per backend under test (host port). */
const FILE = path.join(tmpdir(), `janaza-e2e-invitations-${new URL(baseURL).host.replace(/[^A-Za-z0-9]/g, '-')}.json`);

/** The global bucket refills completely in a minute. */
const REFILL_MS = 60_000;

/** Records that a request to the invitation route has just been answered. Atomic: workers write it concurrently. */
export function recordInvitationSent(): void {
  const temporary = `${FILE}.${process.pid}-${randomUUID()}`;
  writeFileSync(temporary, JSON.stringify({ sentAt: Date.now() }));
  renameSync(temporary, FILE);
}

/** Waits until a minute has passed since a run last sent a request to the invitation route of this backend, if one did. */
export async function waitForInvitationLimit(): Promise<void> {
  let sentAt: number;
  try {
    sentAt = (JSON.parse(readFileSync(FILE, 'utf8')) as { sentAt: number }).sentAt;
  } catch {
    return;
  }
  const wait = Math.min(REFILL_MS, sentAt + REFILL_MS - Date.now());
  if (wait <= 0) return;
  console.log(
    `Waiting ${Math.ceil(wait / 1_000)} s for the invitation rate limit of the backend (30 attempts a minute) to ` +
      'refill: a run less than a minute ago spent it.',
  );
  await new Promise((resolve) => setTimeout(resolve, wait));
}

const SENDING_METHODS = new Set<string>(['get', 'head', 'post', 'put', 'patch', 'delete', 'fetch']);

/** The path a call of `request` targets: its first argument, a URL (relative to baseURL) or a Request. */
function targetPath(target: unknown): string | undefined {
  const url = typeof target === 'string' ? target : (target as { url?: () => string } | undefined)?.url?.();
  return url === undefined ? undefined : new URL(url, baseURL).pathname;
}

/** `request` that records each request it sends to the invitation route (recordInvitationSent), answered or failed. */
export function recordingInvitations(request: APIRequestContext): APIRequestContext {
  return new Proxy(request, {
    get(target, property, receiver) {
      const member: unknown = Reflect.get(target, property, receiver);
      if (typeof member !== 'function') return member;
      const bound = (member as (...args: unknown[]) => unknown).bind(target);
      if (typeof property !== 'string' || !SENDING_METHODS.has(property)) return bound;
      return async (...args: unknown[]): Promise<unknown> => {
        if (targetPath(args[0]) !== INVITATION) return bound(...args);
        try {
          return await bound(...args);
        } finally {
          recordInvitationSent();
        }
      };
    },
  });
}

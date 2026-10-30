import { randomUUID } from 'node:crypto';
import { readFileSync, renameSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';

import type { APIRequestContext } from '@playwright/test';

import { baseURL } from './env';

// The backend accepts 60 requests a minute in total on /api/v1/reports, whatever they hold: a valid report, an invalid
// one, a body too large (413) or not JSON (415), another method (405) (M2-14 spec, section 4, and amendment of
// 2026-10-29, point 5). ReportRateLimiter is a token bucket of 60 that refills one token a second, in memory, on the
// backend's real clock, which the tests cannot drive.
//
// The api project sends about 45 requests to the route (reports.spec.ts, problems.spec.ts, contract.spec.ts): within a
// run, that leaves room for every one of them. The 429 is checked last, once every other test is done
// (tests/last/report-limit.spec.ts, the teardown project of setup): it spends what is left of the minute.
// A run that starts less than a minute after the last request to the route would find the limit spent, and its report
// tests would get 429. So every request the tests send to the route records when it was answered (recordingReports, on
// the request fixture), and global setup (support/run-lock.ts) waits for the rest of that minute before the next run
// starts. In CI each job starts a new backend, and no file exists: nothing waits.

/** The anonymous report route, whose every request takes a token of the global limit. */
export const REPORTS = '/api/v1/reports';

/** One file per backend under test (host port). */
const FILE = path.join(tmpdir(), `janaza-e2e-reports-${new URL(baseURL).host.replace(/[^A-Za-z0-9]/g, '-')}.json`);

/** The global bucket refills completely in a minute. */
const REFILL_MS = 60_000;

/** Records that a request to the report route has just been answered. Atomic: workers write it concurrently. */
export function recordReportsSent(): void {
  const temporary = `${FILE}.${process.pid}-${randomUUID()}`;
  writeFileSync(temporary, JSON.stringify({ sentAt: Date.now() }));
  renameSync(temporary, FILE);
}

/** Waits until a minute has passed since a run last sent a request to the report route of this backend, if one did. */
export async function waitForReportLimit(): Promise<void> {
  let sentAt: number;
  try {
    sentAt = (JSON.parse(readFileSync(FILE, 'utf8')) as { sentAt: number }).sentAt;
  } catch {
    return;
  }
  const wait = Math.min(REFILL_MS, sentAt + REFILL_MS - Date.now());
  if (wait <= 0) return;
  console.log(
    `Waiting ${Math.ceil(wait / 1_000)} s for the report rate limit of the backend (60 requests a minute) to refill: ` +
      'a run less than a minute ago spent it.',
  );
  await new Promise((resolve) => setTimeout(resolve, wait));
}

const SENDING_METHODS = new Set<string>(['get', 'head', 'post', 'put', 'patch', 'delete', 'fetch']);

/** The path a call of `request` targets: its first argument, a URL (relative to baseURL) or a Request. */
function targetPath(target: unknown): string | undefined {
  const url = typeof target === 'string' ? target : (target as { url?: () => string } | undefined)?.url?.();
  return url === undefined ? undefined : new URL(url, baseURL).pathname;
}

/** `request` that records each request it sends to the report route (recordReportsSent), answered or failed. */
export function recordingReports(request: APIRequestContext): APIRequestContext {
  return new Proxy(request, {
    get(target, property, receiver) {
      const member: unknown = Reflect.get(target, property, receiver);
      if (typeof member !== 'function') return member;
      const bound = (member as (...args: unknown[]) => unknown).bind(target);
      if (typeof property !== 'string' || !SENDING_METHODS.has(property)) return bound;
      return async (...args: unknown[]): Promise<unknown> => {
        if (targetPath(args[0]) !== REPORTS) return bound(...args);
        try {
          return await bound(...args);
        } finally {
          recordReportsSent();
        }
      };
    },
  });
}

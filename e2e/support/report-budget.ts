import { readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';

import { baseURL } from './env';

// The backend accepts 60 reports a minute in total (M2-14 spec, section 4: ReportRateLimiter, in memory, on its real
// clock, which the tests cannot drive). A run spends about 45 of them, 22 for the 429 test (reports.spec.ts): within a
// run that leaves room for every test, but a run that starts less than a minute after another one would find the
// limit spent, and its report tests would get 429. The report tests record when they ran; global setup
// (support/run-lock.ts) then waits for the rest of that minute before the next run starts. In CI each job starts a new
// backend, and no file exists: nothing waits.

/** One file per backend under test (host port). */
const FILE = path.join(tmpdir(), `janaza-e2e-reports-${new URL(baseURL).host.replace(/[^A-Za-z0-9]/g, '-')}.json`);

/** The global bucket refills completely in a minute. */
const REFILL_MS = 60_000;

/** Records that this run has just sent reports. */
export function recordReportsSent(): void {
  writeFileSync(FILE, JSON.stringify({ sentAt: Date.now() }));
}

/** Waits until a minute has passed since a run last sent reports to this backend, if one did. */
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
    `Waiting ${Math.ceil(wait / 1_000)} s for the report rate limit of the backend (60 a minute) to refill: a run ` +
      'less than a minute ago spent it.',
  );
  await new Promise((resolve) => setTimeout(resolve, wait));
}

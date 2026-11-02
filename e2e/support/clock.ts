import { type APIRequestContext, expect, request as apiRequest } from '@playwright/test';

import { bearer } from './auth';
import { baseURL, internalHeaders } from './env';
import { signIdToken } from './firebase';

// The driven clock of the e2e stack (M2-20 spec, section 8; M2-23 spec, section 2). In the e2e environment only, the
// backend's clock is the real time plus an offset of 0 to 400 days, which PUT /api/v1/internal/test-clock sets, with the
// internal token. Everything that reads the injected clock moves with it: validations, views, the hourly job, the rate
// limits and the checks of the Firebase ID tokens. The database's clock does not move.
//
// The PUT sets the offset, then runs one pass of the hourly job (expiry and purge) at the new time, synchronously, and
// answers its counters: the tests neither poll nor wait. The same offset again runs a pass without moving time.
//
// The clock is global to the stack: only the tests of the `time` project move it (tests/time/), which runs once every
// other project is done, on one worker (playwright.config.ts). Each of its files sets the offset back to 0 before each
// test and after all of them, and global setup does it at the start of every run (support/run-lock.ts), in case a run was
// interrupted.

export const TEST_CLOCK = '/api/v1/internal/test-clock';

/** The largest offset the backend accepts: 400 days, beyond the 12 months of the private log and of the audit trail. */
export const MAX_OFFSET_SECONDS = 400 * 86_400;

/** What a pass of the hourly job did (M2-20 spec, section 4): numbers only. */
export interface RetentionPassCounts {
  namesEnded: number;
  expired: number;
  privateLogDeleted: number;
  reportCommentsPurged: number;
  reportsDeleted: number;
  publishersPurged: number;
  publishersDeleted: number;
  auditDeleted: number;
  notificationsDeleted: number;
  skipped: number;
  failedSteps: number;
}

/** The answer of PUT /api/v1/internal/test-clock: the driven time, the offset, and the pass run at that time. */
export interface ClockMove {
  now: string;
  offsetSeconds: number;
  pass: RetentionPassCounts;
}

/** The offset this worker last set. A new worker starts at 0: every file of the time project resets it before each test. */
let knownOffsetSeconds = 0;

/** The backend's driven time, as this worker knows it: the real time plus the offset it last set. */
export function drivenNow(): Date {
  return new Date(Date.now() + knownOffsetSeconds * 1_000);
}

/** The offset this worker last set, in seconds. */
export function clockOffsetSeconds(): number {
  return knownOffsetSeconds;
}

/**
 * Sets the offset of the backend's clock to `seconds`, which runs one pass of the hourly job at the new time: its answer.
 * A pass that skips a row or fails a step is a defect: the test fails.
 */
export async function setClockOffset(request: APIRequestContext, seconds: number): Promise<ClockMove> {
  if (!Number.isInteger(seconds) || seconds < 0 || seconds > MAX_OFFSET_SECONDS) {
    throw new Error(`An offset of the driven clock is a whole number of seconds from 0 to ${MAX_OFFSET_SECONDS}`);
  }
  const response = await request.put(TEST_CLOCK, { headers: internalHeaders(), data: { offsetSeconds: seconds } });
  expect(response.status(), `PUT ${TEST_CLOCK}: ${await response.text()}`).toBe(200);
  const move = (await response.json()) as ClockMove;
  knownOffsetSeconds = seconds;
  expect(move.offsetSeconds).toBe(seconds);
  expect(move.pass, 'the pass of the hourly job at the driven time skips no row and fails no step').toMatchObject({
    skipped: 0,
    failedSteps: 0,
  });
  return move;
}

/** Sets the backend's clock back to the real time (offset 0), which runs one pass of the hourly job. */
export function resetClock(request: APIRequestContext): Promise<ClockMove> {
  return setClockOffset(request, 0);
}

/** Runs one pass of the hourly job at the current driven time, without moving it. */
export function runRetentionPass(request: APIRequestContext): Promise<ClockMove> {
  return setClockOffset(request, knownOffsetSeconds);
}

/** The offset that puts the driven clock `marginSeconds` after `instant` (an ISO-8601 instant or a Date). */
export function offsetPast(instant: string | Date, marginSeconds = 60): number {
  const target = (typeof instant === 'string' ? Date.parse(instant) : instant.getTime()) + marginSeconds * 1_000;
  return Math.ceil((target - Date.now()) / 1_000);
}

/** Moves the driven clock to `marginSeconds` (a minute by default) after `instant`, which runs a pass at that time. */
export function moveClockPast(
  request: APIRequestContext,
  instant: string | Date,
  marginSeconds = 60,
): Promise<ClockMove> {
  return setClockOffset(request, offsetPast(instant, marginSeconds));
}

/**
 * Sets the backend's clock back to the real time without a test's request context: for global setup and the afterAll
 * hooks of the time project, where the `request` fixture does not exist.
 */
export async function resetBackendClock(): Promise<void> {
  const context = await apiRequest.newContext({ baseURL });
  try {
    await resetClock(context);
  } finally {
    await context.dispose();
  }
}

/** A signed-in test user whose Authorization header the tests send (support/publishers.ts, SignedIn). */
interface Signed {
  uid: string;
  headers: Record<string, string>;
}

/**
 * Signs the users in again at the driven time: a token signed before a move of the clock has expired for the backend
 * (M2-23 spec, section 2). Replaces their Authorization header.
 */
export async function signInAgain(...users: Signed[]): Promise<void> {
  for (const user of users) user.headers = bearer(await signIdToken(user.uid, { now: drivenNow() }));
}

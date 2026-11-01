import { randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import path from 'node:path';

import { type APIRequestContext, expect } from '@playwright/test';

import { fakeFcmURL } from './env';

// The fake FCM of the e2e stack (e2e/fcm/README.md): it receives the pushes the backend sends and gives them back by
// device token. The backend sends its first pushes with M2-32 (devices and FCM data messages, ADR 0004).

/**
 * The body of a push as the fake FCM records it. Data messages only, with the announcement id and nothing else: no
 * deceased name goes to Google (CLAUDE.md, ADR 0004). M2-32 pins the exact contract.
 */
export interface FcmMessage {
  message: {
    token: string;
    data: Record<string, string>;
    android?: Record<string, unknown>;
  };
}

/** The test-only service account the backend of the e2e stack sends with (e2e/fcm/test-only-service-account.json). */
export interface ServiceAccount {
  project_id: string;
  client_email: string;
  private_key: string;
  token_uri: string;
}

export const serviceAccount = JSON.parse(
  readFileSync(path.resolve(__dirname, '..', 'fcm', 'test-only-service-account.json'), 'utf8'),
) as ServiceAccount;

/** How the fake FCM answers a device token, by its prefix (e2e/fcm/README.md). */
export type TokenBehaviour = 'accepted' | 'unregistered' | 'invalid-argument' | 'sender-id-mismatch' | 'unavailable';

/**
 * A new FCM token of a test device: e2e-, the behaviour of the fake FCM if not accepted, then a random UUID. Unique per
 * call, so that a test only reads its own messages. The log check of the e2e workflow finds one written to a log.
 */
export function deviceToken(behaviour: TokenBehaviour = 'accepted'): string {
  return `e2e-${behaviour === 'accepted' ? '' : `${behaviour}-`}${randomUUID()}`;
}

/** The messages the fake FCM received for this device token, oldest first. */
export async function fcmMessages(request: APIRequestContext, token: string): Promise<FcmMessage[]> {
  const response = await request.get(`${fakeFcmURL}/test/messages`, { params: { token } }).catch((error: unknown) => {
    throw new Error(`No fake FCM on ${fakeFcmURL}: start the stack with infra/bootstrap.sh --e2e.`, { cause: error });
  });
  expect(response.status(), await response.text()).toBe(200);
  return (await response.json()) as FcmMessage[];
}

/** How long a push may take to reach the fake FCM once the backend has something to send. */
export const PUSH_TIMEOUT_MS = 15_000;

/** Polls the fake FCM until it has received `count` messages for this token, and returns them. */
export async function waitForFcmMessages(request: APIRequestContext, token: string, count = 1): Promise<FcmMessage[]> {
  let messages: FcmMessage[] = [];
  await expect
    .poll(
      async () => {
        messages = await fcmMessages(request, token);
        return messages.length;
      },
      { message: `messages received by the fake FCM for one device token`, timeout: PUSH_TIMEOUT_MS },
    )
    .toBeGreaterThanOrEqual(count);
  return messages;
}

/** The announcement id of the messages the tests send to the fake themselves (tests/api/fake-fcm.spec.ts). */
export const SELF_CHECK_ANNOUNCEMENT_ID = 'fake-fcm-check';

/** Every message the fake FCM received since it started, whatever its device token. */
export async function allFcmMessages(request: APIRequestContext): Promise<FcmMessage[]> {
  const response = await request.get(`${fakeFcmURL}/test/all-messages`).catch((error: unknown) => {
    throw new Error(`No fake FCM on ${fakeFcmURL}: start the stack with infra/bootstrap.sh --e2e.`, { cause: error });
  });
  expect(response.status(), `${await response.text()} (an older fake FCM? restart its container)`).toBe(200);
  return (await response.json()) as FcmMessage[];
}

/**
 * The messages the backend sent: every message but the tests' own. Nothing is broadcast before M2-32, and M2-32 keeps
 * the broadcast off until the acceptance of the announcements (M2-23) is green (ADR 0004, point 1).
 */
export async function messagesFromTheBackend(request: APIRequestContext): Promise<FcmMessage[]> {
  // Read loosely: a message of the backend may have another shape than the tests' own.
  return (await allFcmMessages(request)).filter(
    (message) =>
      (message as { message?: { data?: Record<string, unknown> } }).message?.data?.announcementId !==
      SELF_CHECK_ANNOUNCEMENT_ID,
  );
}

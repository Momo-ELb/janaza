import { type APIResponse, expect } from '@playwright/test';

import { type Problem, PROBLEM_JSON } from './api';

// The account routes (/api/v1/me and below) need a Firebase ID token; every other route ignores the Authorization
// header (backend SecurityConfiguration, StageKamp ADR 0006).

/** The account of the signed-in user. Its operations arrive with M2-15: the route is already protected. */
export const ME = '/api/v1/me';

export function bearer(token: string): Record<string, string> {
  return { authorization: `Bearer ${token}` };
}

/**
 * 401 /problems/unauthenticated with `WWW-Authenticate: Bearer`, the answer to a missing or refused token, the same
 * whatever the reason.
 */
export async function expectUnauthenticated(response: APIResponse): Promise<Problem> {
  expect(response.status(), await response.text()).toBe(401);
  expect(response.headers()['content-type']).toBe(PROBLEM_JSON);
  expect(response.headers()['www-authenticate']).toBe('Bearer');
  const problem = (await response.json()) as Problem;
  expect(problem).toMatchObject({
    type: '/problems/unauthenticated',
    title: 'Unauthenticated',
    status: 401,
    detail: expect.any(String),
    instance: new URL(response.url()).pathname,
  });
  return problem;
}

/** A request that passed authentication: neither 401 nor a Bearer challenge. */
export async function expectAuthenticated(response: APIResponse): Promise<void> {
  expect(response.status(), await response.text()).not.toBe(401);
  expect(response.headers()['www-authenticate']).toBeUndefined();
}

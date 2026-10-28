import { type APIResponse, expect } from '@playwright/test';

import { type Problem, PROBLEM_JSON } from './api';

// The account routes (/api/v1/me and below) need a Firebase ID token; every other route ignores the Authorization
// header (backend SecurityConfiguration, StageKamp ADR 0006).

/** The account of the signed-in user. Its operations arrive with M2-15: the route is already protected. */
export const ME = '/api/v1/me';

/** What the account routes send so that no cache keeps account data, errors included (Spring Security defaults). */
export const NO_STORE = {
  'cache-control': 'no-cache, no-store, max-age=0, must-revalidate',
  pragma: 'no-cache',
  expires: '0',
} as const;

export function bearer(token: string): Record<string, string> {
  return { authorization: `Bearer ${token}` };
}

/**
 * 401 /problems/unauthenticated with `WWW-Authenticate: Bearer`, never cached: the answer to a missing or refused token,
 * the same whatever the reason.
 */
export async function expectUnauthenticated(response: APIResponse): Promise<Problem> {
  expect(response.status(), await response.text()).toBe(401);
  const headers = response.headers();
  expect(headers['content-type']).toBe(PROBLEM_JSON);
  expect(headers['www-authenticate']).toBe('Bearer');
  expect(headers).toMatchObject(NO_STORE);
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

/**
 * What an account route answers today to a request that passed authentication: no account operation exists yet, so
 * the 404 /problems/not-found of an unknown route, without a Bearer challenge and never cached. Anything else fails,
 * a 401, a 500 or a 503 included.
 *
 * M2-15: GET /api/v1/me then answers 200 with the account; its callers expect that instead, and only the routes that
 * stay unknown keep this answer.
 */
export async function expectAuthenticatedNotFound(response: APIResponse): Promise<Problem> {
  expect(response.status(), await response.text()).toBe(404);
  const headers = response.headers();
  expect(headers['content-type']).toBe(PROBLEM_JSON);
  expect(headers['www-authenticate']).toBeUndefined();
  expect(headers).toMatchObject(NO_STORE);
  const problem = (await response.json()) as Problem;
  expect(problem).toEqual({
    type: '/problems/not-found',
    title: 'Not found',
    status: 404,
    detail: 'No resource exists at this URL',
    instance: new URL(response.url()).pathname,
  });
  return problem;
}

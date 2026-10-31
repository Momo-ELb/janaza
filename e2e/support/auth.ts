import { type APIResponse, expect } from '@playwright/test';

import { type Problem, PROBLEM_JSON } from './api';

// Deny by default (backend SecurityConfiguration, M2-15 spec, section 4.1): every route needs a Firebase ID token but the
// public ones, which ignore the Authorization header. The admin and publisher routes also need a role, read in the
// database.

/** The account of the signed-in user (M2-15). */
export const ME = '/api/v1/me';

/**
 * The public routes (backend SecurityConfiguration.PUBLIC_PATHS), a path parameter (`;x=y`) after a segment included:
 * no token needed, the Authorization header ignored.
 */
const PUBLIC_PATH =
  /^\/(?:api\/v1\/(?:checklists|organizations|cemeteries|communes|internal)(?:[/;]|$)|api\/v1\/(?:reports|announcements)(?:;|$)|v3\/api-docs(?:[/;]|$)|swagger-ui(?:\.html)?(?:[/;]|$)|actuator\/health(?:[/;]|$)|error(?:;|$))/;

/** The public routes that carry announcements: never cached either (M2-21 spec, section 6). */
const ANNOUNCEMENT_PATH = /^\/api\/v1\/(?:announcements(?:;|$)|internal(?:[/;]|$))/;

/** True when every answer of the route is no-store: every route but the public ones, and those that carry announcements. */
export function isNoStorePath(pathname: string): boolean {
  return !PUBLIC_PATH.test(pathname) || ANNOUNCEMENT_PATH.test(pathname);
}

/** What the routes that are not public send so that no cache keeps their data, errors included (Spring Security defaults). */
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
 * What an unknown route under /api/v1/me answers to a request that passed authentication: the 404 /problems/not-found of
 * an unknown route, without a Bearer challenge and never cached. Anything else fails, a 401, a 500 or a 503 included.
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

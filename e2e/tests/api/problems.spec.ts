import type { APIResponse } from '@playwright/test';

import { type Problem, PROBLEM_JSON } from '../../support/api';
import { NO_STORE } from '../../support/auth';
import { baseURL } from '../../support/env';
import { expect, test } from '../../support/fixtures';

// Errors are RFC 9457 problem details (application/problem+json), never an HTML page nor a Whitelabel error, on every
// route (CLAUDE.md).

/** The security headers of every response (Spring Security defaults), the refused requests included. */
const SECURITY_HEADERS = {
  'x-content-type-options': 'nosniff',
  'x-frame-options': 'DENY',
  'x-xss-protection': '0',
} as const;

/** What Spring would put in a problem of its own: the API's problems never name a resource, a handler or a class. */
const SPRING_INTERNALS = /static resource|endpoint|handler|exception|servlet|spring|org\.|java/i;

test.describe('Unknown routes', () => {
  /** The API's own problem for a URL that no route maps, and nothing else. */
  const notFound = (instance: string): Problem => ({
    type: '/problems/not-found',
    title: 'Not found',
    status: 404,
    detail: 'No resource exists at this URL',
    instance,
  });

  async function expectNotFound(response: APIResponse, path: string): Promise<void> {
    expect(response.status(), await response.text()).toBe(404);
    expect(response.headers()).toMatchObject({ 'content-type': PROBLEM_JSON, ...SECURITY_HEADERS });
    const problem = (await response.json()) as Problem;
    expect(problem.detail).not.toMatch(SPRING_INTERNALS);
    expect(problem).toEqual(notFound(path));
  }

  for (const path of ['/api/v1/no-such-route', '/api/v2/announcements', '/no-such-page']) {
    test(`answer ${path} with the not-found problem, even to a browser`, async ({ request }) => {
      await expectNotFound(await request.get(path, { headers: { accept: 'text/html' } }), path);
    });
  }

  test('answer the not-found problem whatever the method', async ({ request }) => {
    const path = '/api/v1/no-such-route';

    for (const method of ['POST', 'PUT', 'PATCH', 'DELETE', 'OPTIONS']) {
      await test.step(method, async () => {
        await expectNotFound(await request.fetch(path, { method }), path);
      });
    }

    await test.step('HEAD, without a body', async () => {
      const response = await request.head(path);

      expect(response.status()).toBe(404);
      expect(response.headers()).toMatchObject({ 'content-type': PROBLEM_JSON, ...SECURITY_HEADERS });
      expect(await response.text()).toBe('');
    });
  });
});

// The request firewall refuses suspicious URLs and unknown methods (StageKamp spec M1-08) before the security filter
// chain runs; the refusal still carries the security headers, and on the account routes the headers that forbid
// caching. Playwright normalises "/./" and "%2e%2e" in URLs before sending them: the backend tests cover those.
test.describe('Requests the firewall refuses', () => {
  /** The firewall's own message names what it refused: the problem never repeats it. */
  const rejected = (instance: string): Problem => ({
    type: '/problems/request-rejected',
    title: 'Request rejected',
    status: 400,
    detail: 'The request is malformed: its method or its URL is not accepted',
    instance,
  });

  async function expectRejected(response: APIResponse, instance: string): Promise<void> {
    expect(response.status(), await response.text()).toBe(400);
    expect(response.headers()).toMatchObject({ 'content-type': PROBLEM_JSON, ...SECURITY_HEADERS });
    expect(await response.json()).toEqual(rejected(instance));
  }

  for (const path of ['/api/v1/me;x=y', '/api/v1/me//devices']) {
    test(`refuse the account URL ${path} with request-rejected, never cached`, async ({ request }) => {
      const response = await request.get(path);

      await expectRejected(response, path);
      expect(response.headers()).toMatchObject(NO_STORE);
    });
  }

  for (const path of ['/api//v1/me', '/actuator/health;jsessionid=abc']) {
    test(`refuse ${path} with request-rejected`, async ({ request }) => {
      await expectRejected(await request.get(path), path);
    });
  }

  test('refuse the root URL written with two slashes', async ({ request }) => {
    // Absolute: a relative "//" is a URL without a scheme. The instance is the same path as a URI reference
    // (RFC 3986, section 5.2.4): "//" alone would read as an empty authority.
    const response = await request.get(`${new URL(baseURL).origin}//`);

    expect(new URL(response.url()).pathname).toBe('//');
    await expectRejected(response, '/.//');
  });

  test('refuse an unknown HTTP method with request-rejected, never cached on an account route', async ({ request }) => {
    const response = await request.fetch('/api/v1/me', { method: 'FOO' });

    await expectRejected(response, '/api/v1/me');
    expect(response.headers()).toMatchObject(NO_STORE);
  });
});

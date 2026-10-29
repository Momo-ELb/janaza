import type { APIResponse } from '@playwright/test';
import type { Pool } from 'pg';

import { type Problem, PROBLEM_JSON } from '../../support/api';
import { NO_STORE } from '../../support/auth';
import { contentCemetery, contentOrganization } from '../../support/directory';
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

// The problems Spring MVC would build itself (missing parameter, 405, 406, 415) carry a type of the API, a fixed title
// and detail, never Spring's own message (M2-13 spec, section 8): exactly type, title, status, detail and instance, plus
// errors on a 400. Like every problem, they are never cached (M2-12 spec, section 4).
test.describe('Default problems of the existing routes (M2-13, section 8)', () => {
  interface Route {
    path: string;
    params: Record<string, string>;
  }

  /** The public read routes, each with a request that gets a 200 (the content of the repository). */
  async function readRoutes(db: Pool): Promise<{ checklist: Route; withLang: Route[]; all: Route[] }> {
    const organization = await contentOrganization(db, { type: 'COMMUNE' });
    const cemetery = await contentCemetery(db);
    const checklist = { path: '/api/v1/checklists/BRUSSELS/BURIAL_BE', params: { lang: 'FR' } };
    const withLang = [
      checklist,
      { path: '/api/v1/organizations', params: { lang: 'FR' } },
      { path: `/api/v1/organizations/${organization.id}`, params: { lang: 'FR' } },
      { path: '/api/v1/cemeteries', params: { lang: 'FR' } },
      { path: `/api/v1/cemeteries/${cemetery.key}`, params: { lang: 'FR' } },
    ];
    return { checklist, withLang, all: [...withLang, { path: '/api/v1/communes', params: {} }] };
  }

  /** Exactly the five fields of a problem without errors, and no header that would let a cache keep it. */
  async function expectDefaultProblem(response: APIResponse, expected: Problem): Promise<void> {
    expect(response.status(), await response.text()).toBe(expected.status);
    expect(response.headers()).toMatchObject({ 'content-type': PROBLEM_JSON, ...SECURITY_HEADERS });
    const problem = (await response.json()) as Problem;
    expect(problem).toEqual(expected);
    expect(problem.detail).not.toMatch(SPRING_INTERNALS);
    expect(JSON.stringify(problem)).not.toMatch(/Request method|about:blank/);
    // Soft: every route is reported, not only the first one.
    expect.soft(response.headers().etag, `no ETag on a problem (${expected.instance ?? ''})`).toBeUndefined();
    expect
      .soft(response.headers()['cache-control'], `no Cache-Control on a problem (${expected.instance ?? ''})`)
      .toBeUndefined();
  }

  test('answer a missing required parameter with invalid-parameter "is required"', async ({ request, db }) => {
    for (const { path } of (await readRoutes(db)).withLang) {
      await test.step(path, async () => {
        const response = await request.get(path);

        expect(response.status(), await response.text()).toBe(400);
        expect(await response.json()).toEqual({
          type: '/problems/invalid-parameter',
          title: 'Invalid parameter',
          status: 400,
          detail: 'lang: is required',
          instance: path,
          errors: [{ parameter: 'lang', message: 'is required' }],
        });
        expect(response.headers().etag).toBeUndefined();
        expect(response.headers()['cache-control']).toBeUndefined();
      });
    }
  });

  test('answer another method on a read route with method-not-allowed and Allow', async ({ request, db }) => {
    for (const { path, params } of (await readRoutes(db)).all) {
      for (const method of ['POST', 'PUT', 'PATCH', 'DELETE']) {
        await test.step(`${method} ${path}`, async () => {
          const response = await request.fetch(path, { method, params, data: {} });

          await expectDefaultProblem(response, {
            type: '/problems/method-not-allowed',
            title: 'Method not allowed',
            status: 405,
            detail: 'This URL does not accept this HTTP method',
            instance: path,
          });
          expect(
            response
              .headers()
              .allow?.split(',')
              .map((allowed) => allowed.trim()),
          ).toContain('GET');
        });
      }
    }
  });

  test('answer another method on POST /api/v1/reports with method-not-allowed and Allow: POST', async ({ request }) => {
    for (const method of ['GET', 'PUT', 'PATCH', 'DELETE']) {
      await test.step(method, async () => {
        const response = await request.fetch('/api/v1/reports', { method });

        await expectDefaultProblem(response, {
          type: '/problems/method-not-allowed',
          title: 'Method not allowed',
          status: 405,
          detail: 'This URL does not accept this HTTP method',
          instance: '/api/v1/reports',
        });
        expect(
          response
            .headers()
            .allow?.split(',')
            .map((allowed) => allowed.trim()),
        ).toContain('POST');
      });
    }
  });

  for (const accept of ['application/xml', 'text/html']) {
    test(`answer Accept: ${accept} with not-acceptable, as application/problem+json`, async ({ request, db }) => {
      for (const { path, params } of (await readRoutes(db)).all) {
        await test.step(path, async () => {
          await expectDefaultProblem(await request.get(path, { params, headers: { accept } }), {
            type: '/problems/not-acceptable',
            title: 'Not acceptable',
            status: 406,
            detail: 'This resource is only available as application/json',
            instance: path,
          });
        });
      }
    });
  }

  for (const contentType of ['text/plain', 'application/xml', 'application/x-www-form-urlencoded']) {
    test(`answer a report body of ${contentType} with unsupported-media-type and Accept`, async ({ request }) => {
      const response = await request.post('/api/v1/reports', {
        data: 'type=OTHER',
        headers: { 'content-type': contentType },
      });

      await expectDefaultProblem(response, {
        type: '/problems/unsupported-media-type',
        title: 'Unsupported media type',
        status: 415,
        detail: 'The request body must be application/json',
        instance: '/api/v1/reports',
      });
      expect(response.headers().accept).toBe('application/json');
    });
  }

  test('keep the answer of Spring to HEAD and OPTIONS on an existing route', async ({ request, db }) => {
    const { checklist } = await readRoutes(db);

    const head = await request.head(checklist.path, { params: checklist.params });
    expect(head.status()).toBe(200);
    expect(await head.text()).toBe('');

    const options = await request.fetch(checklist.path, { method: 'OPTIONS', params: checklist.params });
    expect(options.status()).toBe(200);
    expect(
      options
        .headers()
        .allow?.split(',')
        .map((allowed) => allowed.trim()),
    ).toEqual(expect.arrayContaining(['GET', 'HEAD']));
  });
});

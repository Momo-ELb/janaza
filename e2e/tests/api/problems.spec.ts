import { expectProblem, type Problem, PROBLEM_JSON } from '../../support/api';
import { expect, test } from '../../support/fixtures';

// Errors are RFC 9457 problem details (application/problem+json), never an HTML page nor a Whitelabel error, on every
// route (CLAUDE.md).
test.describe('Problem details', () => {
  for (const path of ['/api/v1/no-such-route', '/api/v2/announcements', '/no-such-page']) {
    test(`answers an unknown route ${path} with a 404 problem`, async ({ request }) => {
      const response = await request.get(path, { headers: { accept: 'text/html' } });

      expect(response.status(), await response.text()).toBe(404);
      expect(response.headers()['content-type']).toBe(PROBLEM_JSON);
      const problem = (await response.json()) as Partial<Problem>;
      // RFC 9457, section 3.1.1: a problem without a type is of type about:blank, whose title is the status phrase.
      expect({ ...problem, type: problem.type ?? 'about:blank' }).toMatchObject({
        type: expect.stringMatching(/^(about:blank|\/problems\/not-found)$/),
        title: expect.any(String),
        status: 404,
        instance: path,
      });
    });
  }

  // The request firewall refuses suspicious URLs and unknown methods (StageKamp spec M1-08). Playwright normalises
  // "/./" and "%2e%2e" in URLs before sending them: the backend tests cover those.
  const rejected = { status: 400, type: '/problems/request-rejected', title: 'Request rejected' };

  for (const path of ['/api/v1/me;x=y', '/api//v1/me', '/actuator/health;jsessionid=abc']) {
    test(`refuses ${path} with request-rejected`, async ({ request }) => {
      await expectProblem(await request.get(path), rejected);
    });
  }

  test('refuses an unknown HTTP method with request-rejected', async ({ request }) => {
    await expectProblem(await request.fetch('/api/v1/me', { method: 'FOO' }), rejected);
  });
});

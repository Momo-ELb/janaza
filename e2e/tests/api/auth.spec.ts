import type { Problem } from '../../support/api';
import { bearer, expectAuthenticated, expectUnauthenticated, ME } from '../../support/auth';
import { expect, test } from '../../support/fixtures';
import { forgedTokens, nowInSeconds, signIdToken, testKey } from '../../support/firebase';

// Firebase ID tokens on the account routes, /api/v1/me and below (StageKamp ADR 0006). The tests sign their tokens
// with the test-only keys that the key server of the e2e stack publishes for the project janaza-e2e
// (infra/bootstrap.sh --e2e). No account operation exists yet (M2-15): a request that passes authentication gets the
// 404 of an unknown route.

/** An account route that stays unknown once the account operations exist: 404 after authentication. */
const UNKNOWN_ACCOUNT_ROUTE = `${ME}/no-such-route`;

/** The part of a 401 that must not depend on why the token was refused. */
const sameForEveryCause = ({ type, title, status, detail }: Problem) => ({ type, title, status, detail });

test.describe('/api/v1/me without a valid Firebase ID token', () => {
  test('answers 401 unauthenticated without a token', async ({ request }) => {
    await expectUnauthenticated(await request.get(ME));
  });

  test('answers 401 on every account route, unknown ones included', async ({ request }) => {
    for (const path of [`${ME}/`, `${ME}/devices`, UNKNOWN_ACCOUNT_ROUTE]) {
      await test.step(path, async () => {
        await expectUnauthenticated(await request.get(path));
      });
    }
  });

  for (const { name, token } of forgedTokens) {
    test(`refuses a token ${name}, without saying why`, async ({ request, users }) => {
      const problem = await expectUnauthenticated(await request.get(ME, { headers: bearer(await token(users.uid())) }));

      expect(sameForEveryCause(problem)).toEqual(sameForEveryCause(await expectUnauthenticated(await request.get(ME))));
    });
  }

  const headers: { name: string; headers: (token: string) => Record<string, string> }[] = [
    { name: 'an empty bearer token', headers: () => ({ authorization: 'Bearer ' }) },
    { name: 'the token without the Bearer scheme', headers: (token) => ({ authorization: token }) },
    { name: 'Basic credentials', headers: () => ({ authorization: `Basic ${btoa('e2e-user:secret')}` }) },
    { name: 'the token in another header', headers: (token) => ({ 'x-firebase-token': token }) },
  ];
  for (const { name, headers: headersOf } of headers) {
    test(`refuses ${name}`, async ({ request, users }) => {
      await expectUnauthenticated(await request.get(ME, { headers: headersOf(await users.token()) }));
    });
  }

  test('does not read a token from the query string', async ({ request, users }) => {
    await expectUnauthenticated(await request.get(ME, { params: { access_token: await users.token() } }));
  });
});

test.describe('/api/v1/me with a valid Firebase ID token', () => {
  test('lets a janaza-e2e token through', async ({ request, users }) => {
    await expectAuthenticated(await request.get(ME, { headers: bearer(await users.token()) }));
  });

  test('lets a token through to the 404 problem of an unknown account route', async ({ request, users }) => {
    const response = await request.get(UNKNOWN_ACCOUNT_ROUTE, { headers: bearer(await users.token()) });

    await expectAuthenticated(response);
    expect(response.status()).toBe(404);
    expect(response.headers()['content-type']).toBe('application/problem+json');
    // Account data is never cached, errors included.
    expect(response.headers()['cache-control']).toBe('no-cache, no-store, max-age=0, must-revalidate');
  });

  test('accepts a token signed by either published key', async ({ request, users }) => {
    const uid = users.uid();

    for (const index of [0, 1]) {
      await test.step(`key ${index}`, async () => {
        const key = testKey(index);
        const token = await signIdToken(uid, { header: { kid: key.kid }, key: key.privateKey });

        await expectAuthenticated(await request.get(UNKNOWN_ACCOUNT_ROUTE, { headers: bearer(token) }));
      });
    }
  });

  test('accepts a token with only the claims Firebase requires', async ({ request, users }) => {
    const now = nowInSeconds();
    const token = await users.token({
      claims: {
        name: undefined,
        email: undefined,
        email_verified: undefined,
        firebase: undefined,
        user_id: undefined,
        auth_time: now - 60,
        iat: now - 60,
        exp: now + 600,
      },
    });

    await expectAuthenticated(await request.get(UNKNOWN_ACCOUNT_ROUTE, { headers: bearer(token) }));
  });

  // 60 seconds of tolerance on exp, iat and auth_time (backend FirebaseTokenValidator).
  test('tolerates 20 seconds of clock skew', async ({ request, users }) => {
    const now = nowInSeconds();
    const expired = await users.token({ claims: { iat: now - 3600, exp: now - 20 } });
    const early = await users.token({ claims: { auth_time: now + 20, iat: now + 20, exp: now + 3620 } });

    await expectAuthenticated(await request.get(UNKNOWN_ACCOUNT_ROUTE, { headers: bearer(expired) }));
    await expectAuthenticated(await request.get(UNKNOWN_ACCOUNT_ROUTE, { headers: bearer(early) }));
  });
});

// Public routes ignore the Authorization header: an expired token never breaks a public read.
test.describe('Public routes with an Authorization header', () => {
  const badHeaders: { name: string; authorization: () => Promise<string> }[] = [
    { name: 'a malformed bearer token', authorization: () => Promise.resolve('Bearer not-a-jwt') },
    {
      name: 'an expired token',
      authorization: async () =>
        `Bearer ${await signIdToken('e2e-public', { claims: { iat: nowInSeconds() - 7200, exp: nowInSeconds() - 3600 } })}`,
    },
    {
      name: 'a token of another Firebase project',
      authorization: async () => `Bearer ${await signIdToken('e2e-public', { claims: { aud: 'janaza-local' } })}`,
    },
  ];

  for (const { name, authorization } of badHeaders) {
    test(`answer normally with ${name}`, async ({ request }) => {
      const headers = { authorization: await authorization() };

      for (const path of ['/v3/api-docs', '/actuator/health']) {
        await test.step(`GET ${path}`, async () => {
          const response = await request.get(path, { headers });

          expect(response.status(), await response.text()).toBe(200);
          expect(response.headers()['www-authenticate']).toBeUndefined();
        });
      }
    });
  }
});

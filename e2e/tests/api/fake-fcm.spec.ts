import { createPrivateKey } from 'node:crypto';

import { SignJWT } from 'jose';

import { fakeFcmURL } from '../../support/env';
import { deviceToken, fcmMessages, SELF_CHECK_ANNOUNCEMENT_ID, serviceAccount } from '../../support/fcm';
import { unpublishedKey } from '../../support/firebase';
import { expect, test } from '../../support/fixtures';

// The fake FCM of the e2e stack (e2e/fcm/README.md), which receives the pushes from M2-32 on. It refuses what Google
// refuses on the way to a send, so that the delivery tests will also prove the backend signs in as the service account:
// an assertion signed by another key, or a send without the access token it gets in exchange.

const assertion = (key = createPrivateKey(serviceAccount.private_key)): Promise<string> =>
  new SignJWT({ scope: 'https://www.googleapis.com/auth/firebase.messaging' })
    .setProtectedHeader({ alg: 'RS256', typ: 'JWT' })
    .setIssuer(serviceAccount.client_email)
    .setAudience(serviceAccount.token_uri)
    .setIssuedAt()
    .setExpirationTime('1h')
    .sign(key);

test.describe('Fake FCM', () => {
  test('is up, for the test-only service account of janaza-e2e', async ({ request }) => {
    const response = await request.get(`${fakeFcmURL}/health`);

    expect(response.status()).toBe(200);
    expect(await response.json()).toEqual({ status: 'UP' });
    expect(serviceAccount).toMatchObject({
      project_id: 'janaza-e2e',
      client_email: 'test-only-fcm-sender@janaza-e2e.iam.gserviceaccount.com',
      token_uri: 'http://fcm:8080/token',
    });
  });

  test('sends only with the access token of an assertion signed by the service account', async ({ request }) => {
    const token = deviceToken();
    const message = { message: { token, data: { announcementId: SELF_CHECK_ANNOUNCEMENT_ID } } };
    const send = (authorization: string) =>
      request.post(`${fakeFcmURL}/v1/projects/${serviceAccount.project_id}/messages:send`, {
        headers: { authorization },
        data: message,
      });
    const exchange = (signed: string) =>
      request.post(`${fakeFcmURL}/token`, {
        form: { grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion: signed },
      });

    const forged = await exchange(await assertion(unpublishedKey()));
    expect(forged.status()).toBe(400);
    expect(await forged.json()).toMatchObject({ error: 'invalid_grant' });
    const unauthenticated = await send('Bearer ya29.e2e-not-issued');
    expect(unauthenticated.status()).toBe(401);
    expect(await unauthenticated.json()).toMatchObject({ error: { code: 401, status: 'UNAUTHENTICATED' } });

    const granted = await exchange(await assertion());
    expect(granted.status()).toBe(200);
    const { access_token: accessToken } = (await granted.json()) as { access_token: string };
    const accepted = await send(`Bearer ${accessToken}`);

    expect(accepted.status()).toBe(200);
    expect(await accepted.json()).toEqual({
      name: expect.stringMatching(new RegExp(`^projects/${serviceAccount.project_id}/messages/`)),
    });
    expect(await fcmMessages(request, token), 'only the message sent with the access token').toEqual([message]);
  });

  test('answers a test device token with the FCM error of its prefix', async ({ request }) => {
    const granted = await request.post(`${fakeFcmURL}/token`, {
      form: { grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion: await assertion() },
    });
    const { access_token: accessToken } = (await granted.json()) as { access_token: string };

    const response = await request.post(`${fakeFcmURL}/v1/projects/${serviceAccount.project_id}/messages:send`, {
      headers: { authorization: `Bearer ${accessToken}` },
      data: { message: { token: deviceToken('unregistered'), data: { announcementId: SELF_CHECK_ANNOUNCEMENT_ID } } },
    });

    expect(response.status()).toBe(404);
    expect(await response.json()).toMatchObject({
      error: { code: 404, status: 'NOT_FOUND', details: [{ errorCode: 'UNREGISTERED' }] },
    });
  });
});

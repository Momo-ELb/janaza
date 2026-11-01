import { createPublicKey, randomBytes, verify } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { createServer, type IncomingMessage, type ServerResponse } from 'node:http';

// Fake FCM of the e2e stack (StageKamp ADR 0008), run by Node from this file (type stripping, no npm dependency). It
// plays both Google endpoints the backend calls, with their formats (README.md):
// - the OAuth 2.0 token exchange at the token_uri of the test-only service account (JWT bearer flow);
// - POST /v1/projects/<project>/messages:send of FCM's HTTP v1 API, with error answers for special device tokens.
// It records every message it receives, and the tests read them back by device token: GET /test/messages?token=...,
// or all at once: GET /test/all-messages.

interface ServiceAccount {
  project_id: string;
  client_email: string;
  private_key: string;
  token_uri: string;
}

const serviceAccount = JSON.parse(
  readFileSync(process.env.SERVICE_ACCOUNT_FILE ?? '/srv/fcm/test-only-service-account.json', 'utf8'),
) as ServiceAccount;
const publicKey = createPublicKey(serviceAccount.private_key);
const PORT = Number(process.env.PORT ?? 8080);
const SCOPE = 'https://www.googleapis.com/auth/firebase.messaging';
const JWT_BEARER = 'urn:ietf:params:oauth:grant-type:jwt-bearer';
const TOKEN_PATH = new URL(serviceAccount.token_uri).pathname;
const SEND_PATH = `/v1/projects/${serviceAccount.project_id}/messages:send`;
const ACCESS_TOKEN_SECONDS = 3600;
/** Google refuses an assertion valid for more than an hour, or issued in the future beyond a little clock skew. */
const MAX_ASSERTION_SECONDS = 3600;
const CLOCK_SKEW_SECONDS = 60;
const MAX_BODY_BYTES = 64 * 1024;

/** Access tokens handed out, with their expiry (ms). */
const accessTokens = new Map<string, number>();
// shortcut: kept for the life of the container (a few hundred bytes a message); restart the stack to clear them.
const messagesByToken = new Map<string, unknown[]>();

type Answer = [status: number, body: object];

const FCM_ERROR = 'type.googleapis.com/google.firebase.fcm.v1.FcmError';

/** FCM's answers to the device tokens that start with these prefixes (FCM HTTP v1 error format, README.md). */
const errorTokens: { prefix: string; answer: Answer }[] = [
  {
    prefix: 'e2e-unregistered-',
    answer: [
      404,
      {
        error: {
          code: 404,
          message: 'Requested entity was not found.',
          status: 'NOT_FOUND',
          details: [{ '@type': FCM_ERROR, errorCode: 'UNREGISTERED' }],
        },
      },
    ],
  },
  {
    prefix: 'e2e-invalid-argument-',
    answer: [
      400,
      {
        error: {
          code: 400,
          message: 'The registration token is not a valid FCM registration token',
          status: 'INVALID_ARGUMENT',
          details: [
            { '@type': FCM_ERROR, errorCode: 'INVALID_ARGUMENT' },
            {
              '@type': 'type.googleapis.com/google.rpc.BadRequest',
              fieldViolations: [{ field: 'message.token', description: 'Invalid registration token' }],
            },
          ],
        },
      },
    ],
  },
  {
    prefix: 'e2e-sender-id-mismatch-',
    answer: [
      403,
      {
        error: {
          code: 403,
          message: 'SenderId mismatch',
          status: 'PERMISSION_DENIED',
          details: [{ '@type': FCM_ERROR, errorCode: 'SENDER_ID_MISMATCH' }],
        },
      },
    ],
  },
  {
    prefix: 'e2e-unavailable-',
    answer: [
      503,
      {
        error: {
          code: 503,
          message: 'The service is currently unavailable.',
          status: 'UNAVAILABLE',
          details: [{ '@type': FCM_ERROR, errorCode: 'UNAVAILABLE' }],
        },
      },
    ],
  },
];

const googleError = (code: number, status: string, message: string): Answer => [
  code,
  { error: { code, message, status } },
];

function decodePart(part: string | undefined): Record<string, unknown> | undefined {
  try {
    return JSON.parse(Buffer.from(part ?? '', 'base64url').toString('utf8')) as Record<string, unknown>;
  } catch {
    return undefined;
  }
}

/** Why Google would refuse this assertion of the service account, or undefined when it would accept it. */
function assertionProblem(assertion: string): string | undefined {
  const [header, payload, signature, ...rest] = assertion.split('.');
  const headerJson = decodePart(header);
  const claims = decodePart(payload);
  if (rest.length > 0 || signature === undefined || !headerJson || !claims) return 'not a JWT';
  if (headerJson.alg !== 'RS256') return 'alg is not RS256';
  const signed = Buffer.from(`${header ?? ''}.${payload ?? ''}`);
  if (!verify('RSA-SHA256', signed, publicKey, Buffer.from(signature, 'base64url'))) return 'invalid signature';
  if (claims.iss !== serviceAccount.client_email) return 'iss is not the client_email of the service account';
  if (typeof claims.scope !== 'string' || !claims.scope.split(' ').includes(SCOPE)) return `scope lacks ${SCOPE}`;
  if (claims.aud !== serviceAccount.token_uri) return 'aud is not the token_uri of the service account';
  const now = Date.now() / 1000;
  const { iat, exp } = claims;
  if (typeof iat !== 'number' || typeof exp !== 'number') return 'iat or exp is missing';
  if (iat > now + CLOCK_SKEW_SECONDS || exp <= now || exp - iat > MAX_ASSERTION_SECONDS) return 'invalid iat or exp';
  return undefined;
}

/** The token exchange of the JWT bearer flow: a form with grant_type and assertion. */
function exchangeToken(body: string): Answer {
  const form = new URLSearchParams(body);
  if (form.get('grant_type') !== JWT_BEARER) {
    return [400, { error: 'unsupported_grant_type', error_description: 'Invalid grant_type.' }];
  }
  const problem = assertionProblem(form.get('assertion') ?? '');
  if (problem !== undefined) return [400, { error: 'invalid_grant', error_description: `Invalid JWT: ${problem}.` }];
  // ya29. like Google's access tokens; e2e- so that the log check of the e2e workflow finds one written to a log.
  const accessToken = `ya29.e2e-${randomBytes(32).toString('base64url')}`;
  accessTokens.set(accessToken, Date.now() + ACCESS_TOKEN_SECONDS * 1000);
  return [200, { access_token: accessToken, expires_in: ACCESS_TOKEN_SECONDS, token_type: 'Bearer' }];
}

function sendMessage(request: IncomingMessage, body: string): Answer {
  const accessToken = /^Bearer (\S+)$/.exec(request.headers.authorization ?? '')?.[1] ?? '';
  if ((accessTokens.get(accessToken) ?? 0) < Date.now()) {
    return googleError(
      401,
      'UNAUTHENTICATED',
      'Request had invalid authentication credentials. Expected OAuth 2 access token, login cookie or other valid ' +
        'authentication credential.',
    );
  }
  let message: { message?: { token?: unknown } } | undefined;
  try {
    message = JSON.parse(body) as typeof message;
  } catch {
    return googleError(400, 'INVALID_ARGUMENT', 'Invalid JSON payload received.');
  }
  const token = message?.message?.token;
  if (typeof token !== 'string' || token === '') {
    return googleError(400, 'INVALID_ARGUMENT', 'Recipient of the message is not set.');
  }
  messagesByToken.set(token, [...(messagesByToken.get(token) ?? []), message]);
  const error = errorTokens.find(({ prefix }) => token.startsWith(prefix));
  if (error) return error.answer;
  const id = `0:${Date.now()}%${randomBytes(8).toString('hex')}`;
  return [200, { name: `projects/${serviceAccount.project_id}/messages/${id}` }];
}

function route(request: IncomingMessage, body: string): Answer {
  const url = new URL(request.url ?? '/', 'http://fcm');
  const key = `${request.method ?? ''} ${url.pathname}`;
  if (key === 'GET /health') return [200, { status: 'UP' }];
  if (key === `POST ${TOKEN_PATH}`) return exchangeToken(body);
  if (key === `POST ${SEND_PATH}`) return sendMessage(request, body);
  if (key === 'GET /test/messages') {
    const token = url.searchParams.get('token');
    if (!token) return [400, { error: 'token is required' }];
    return [200, messagesByToken.get(token) ?? []];
  }
  // Every message received, whatever its device token: what proves that nothing was broadcast (ADR 0004, point 1).
  if (key === 'GET /test/all-messages') return [200, [...messagesByToken.values()].flat()];
  return googleError(404, 'NOT_FOUND', `No ${key}.`);
}

function reply(response: ServerResponse, [status, body]: Answer): void {
  response.writeHead(status, { 'content-type': 'application/json; charset=UTF-8' });
  response.end(JSON.stringify(body));
}

const server = createServer((request, response) => {
  const chunks: Buffer[] = [];
  let size = 0;
  request.on('data', (chunk: Buffer) => {
    size += chunk.length;
    if (size <= MAX_BODY_BYTES) chunks.push(chunk);
  });
  request.on('end', () => {
    if (size > MAX_BODY_BYTES) {
      reply(response, googleError(413, 'INVALID_ARGUMENT', 'Request payload too large.'));
      return;
    }
    reply(response, route(request, Buffer.concat(chunks).toString('utf8')));
  });
});

server.listen(PORT, () => {
  console.log(`Fake FCM on port ${PORT}: token ${TOKEN_PATH}, send ${SEND_PATH} (TEST ONLY)`);
});
// PID 1 of its container: stop at once on docker stop.
process.on('SIGTERM', () => process.exit(0));

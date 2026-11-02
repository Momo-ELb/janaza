import { createPrivateKey, createPublicKey, generateKeyPairSync, type KeyObject, randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import path from 'node:path';

import { base64url, type JWTHeaderParameters, SignJWT } from 'jose';

import { E2E_UID_PREFIX } from './db';

// Fake Firebase ID tokens, signed with the TEST-ONLY keys of e2e/firebase/. Only the e2e stack trusts them: its key
// server publishes their certificates in Google's format, and the backend verifies the tokens as it verifies Google's
// (StageKamp ADR 0006, spec M1-08 section 1). Start it with infra/bootstrap.sh --e2e.

/** Firebase project of the e2e stack (FIREBASE_PROJECT_ID in infra/compose.e2e.yaml). */
export const PROJECT_ID = 'janaza-e2e';
export const ISSUER = `https://securetoken.google.com/${PROJECT_ID}`;

const FIREBASE_DIR = path.resolve(__dirname, '..', 'firebase');

export interface TestKey {
  kid: string;
  /** The PEM certificate, as the key server publishes it. */
  certificate: string;
  privateKey: KeyObject;
}

/** The key list of the e2e key server: kid -> PEM certificate, as Google publishes it. */
const publishedCertificates = JSON.parse(
  readFileSync(path.join(FIREBASE_DIR, 'public', 'x509.json'), 'utf8'),
) as Record<string, string>;

/** The published keys, with their private keys. Tokens are signed with the first one unless a test says otherwise. */
export const testKeys: TestKey[] = Object.entries(publishedCertificates).map(([kid, certificate]) => ({
  kid,
  certificate,
  privateKey: createPrivateKey(readFileSync(path.join(FIREBASE_DIR, 'test-only-keys', `${kid}.pem`))),
}));

export function testKey(index: number): TestKey {
  const key = testKeys[index];
  if (!key) throw new Error(`No test key ${index} in e2e/firebase/public/x509.json: run generate-test-keys.sh`);
  return key;
}

let attackerKey: KeyObject | undefined;

/** An RSA key the key server does not publish: what someone who forges tokens signs with. */
export function unpublishedKey(): KeyObject {
  attackerKey ??= generateKeyPairSync('rsa', { modulusLength: 2048 }).privateKey;
  return attackerKey;
}

export function nowInSeconds(): number {
  return Math.floor(Date.now() / 1000);
}

/** A new Firebase UID of a test user: e2e- and a random UUID (40 characters), padded with x up to `length`. */
export function testUid(length = 40): string {
  return `${E2E_UID_PREFIX}${randomUUID()}`.padEnd(length, 'x');
}

/**
 * An e-mail of the tokens: fictitious, and never written to the backend's logs (N16). The e2e workflow fails when
 * @example.invalid shows up there.
 */
export const TEST_EMAIL = 'e2e.user@example.invalid';

/** The claims of an ID token Firebase issues after a Google sign-in, one hour valid, for a fictitious user. */
export function idTokenClaims(uid: string, now = nowInSeconds()): Record<string, unknown> {
  return {
    name: 'E2E User',
    iss: ISSUER,
    aud: PROJECT_ID,
    auth_time: now - 300,
    user_id: uid,
    sub: uid,
    iat: now - 5,
    exp: now - 5 + 3600,
    email: TEST_EMAIL,
    email_verified: true,
    firebase: { identities: { email: [TEST_EMAIL] }, sign_in_provider: 'google.com' },
  };
}

export interface TokenOptions {
  /**
   * The time the token is issued at (iat, auth_time and exp follow): now by default. The tests of the driven clock pass
   * drivenNow() (support/clock.ts), or the backend, whose clock has moved, would refuse the token as expired.
   */
  now?: Date;
  /** Claims added or replaced; `undefined` removes one. */
  claims?: Record<string, unknown>;
  /** Header parameters added or replaced (alg, kid...); `undefined` removes one. */
  header?: Record<string, unknown>;
  /** The signing key: by default, the private key of the first published test key. */
  key?: KeyObject | Uint8Array;
}

function withoutUndefined(object: Record<string, unknown>): Record<string, unknown> {
  return Object.fromEntries(Object.entries(object).filter(([, value]) => value !== undefined));
}

/** A Firebase ID token of the user `uid`, valid unless the options make it otherwise. */
export function signIdToken(uid: string, options: TokenOptions = {}): Promise<string> {
  const key = testKey(0);
  const header = withoutUndefined({ alg: 'RS256', kid: key.kid, typ: 'JWT', ...options.header });
  const issuedAt = options.now === undefined ? nowInSeconds() : Math.floor(options.now.getTime() / 1000);
  const claims = withoutUndefined({ ...idTokenClaims(uid, issuedAt), ...options.claims });
  return new SignJWT(claims)
    .setProtectedHeader(header as unknown as JWTHeaderParameters)
    .sign(options.key ?? key.privateKey);
}

function encodePart(part: object): string {
  return base64url.encode(JSON.stringify(part));
}

/** `alg: none`: the claims of a valid token, a published kid, and no signature. */
export function unsignedIdToken(uid: string): string {
  return `${encodePart({ alg: 'none', kid: testKey(0).kid, typ: 'JWT' })}.${encodePart(idTokenClaims(uid))}.`;
}

/** The token with one character of its signature changed, in the middle (the last one may only hold padding bits). */
export function withTamperedSignature(token: string): string {
  const [header, payload, signature = ''] = token.split('.');
  const middle = Math.floor(signature.length / 2);
  const replacement = signature[middle] === 'A' ? 'B' : 'A';
  return `${header}.${payload}.${signature.slice(0, middle)}${replacement}${signature.slice(middle + 1)}`;
}

/** The token with its claims changed after signing (another user), its signature kept. */
export function withTamperedClaims(token: string, claims: Record<string, unknown>): string {
  const [header, payload = '', signature] = token.split('.');
  const original = JSON.parse(new TextDecoder().decode(base64url.decode(payload))) as Record<string, unknown>;
  return `${header}.${encodePart({ ...original, ...claims })}.${signature}`;
}

/** A published key as PEM text: the "secret" of an HS256 token in an algorithm confusion attack. */
export function publicKeyAsSecret(form: 'certificate' | 'spki'): Uint8Array {
  const key = testKey(0);
  const pem =
    form === 'certificate'
      ? key.certificate
      : createPublicKey(key.privateKey).export({ type: 'spki', format: 'pem' }).toString();
  return new TextEncoder().encode(pem);
}

export interface ForgedToken {
  name: string;
  token: (uid: string) => Promise<string>;
}

const MINUTE = 60;
/** Beyond the 60 seconds of clock skew the backend tolerates. */
const BEYOND_SKEW = 5 * MINUTE;

/**
 * Tokens the backend must refuse with 401 (StageKamp spec M1-08, section 4), each with the user it claims to be. The
 * ones that break a claim rule are signed with a published key, so each one fails on a single rule.
 */
export const forgedTokens: ForgedToken[] = [
  // Validity in time.
  {
    name: 'expired 5 minutes ago',
    token: (uid) => {
      const now = nowInSeconds();
      return signIdToken(uid, { claims: { auth_time: now - 7200, iat: now - 3900, exp: now - BEYOND_SKEW } });
    },
  },
  {
    name: 'issued 5 minutes in the future (iat)',
    token: (uid) => signIdToken(uid, { claims: { iat: nowInSeconds() + BEYOND_SKEW } }),
  },
  {
    name: 'authenticated 5 minutes in the future (auth_time)',
    token: (uid) => signIdToken(uid, { claims: { auth_time: nowInSeconds() + BEYOND_SKEW } }),
  },
  { name: 'without exp', token: (uid) => signIdToken(uid, { claims: { exp: undefined } }) },
  { name: 'without iat', token: (uid) => signIdToken(uid, { claims: { iat: undefined } }) },
  { name: 'without auth_time', token: (uid) => signIdToken(uid, { claims: { auth_time: undefined } }) },
  // Audience and issuer.
  {
    name: 'for another Firebase project (aud janaza-local)',
    token: (uid) => signIdToken(uid, { claims: { aud: 'janaza-local' } }),
  },
  {
    name: "for StageKamp's e2e project (aud and iss stagekamp-e2e)",
    token: (uid) =>
      signIdToken(uid, { claims: { aud: 'stagekamp-e2e', iss: 'https://securetoken.google.com/stagekamp-e2e' } }),
  },
  { name: 'without aud', token: (uid) => signIdToken(uid, { claims: { aud: undefined } }) },
  {
    name: 'issued for another Firebase project (iss)',
    token: (uid) => signIdToken(uid, { claims: { iss: 'https://securetoken.google.com/janaza-local' } }),
  },
  {
    name: 'issued by Google accounts instead of Firebase (iss)',
    token: (uid) => signIdToken(uid, { claims: { iss: 'https://accounts.google.com' } }),
  },
  { name: 'without iss', token: (uid) => signIdToken(uid, { claims: { iss: undefined } }) },
  // Subject.
  { name: 'with an empty sub', token: (uid) => signIdToken(uid, { claims: { sub: '', user_id: '' } }) },
  { name: 'without sub', token: (uid) => signIdToken(uid, { claims: { sub: undefined } }) },
  {
    name: 'with a sub of 129 characters',
    token: (uid) => {
      const long = uid.padEnd(129, 'x');
      return signIdToken(long, { claims: { sub: long, user_id: long } });
    },
  },
  // Identity: an account needs a real sign-in.
  {
    name: 'of an anonymous sign-in',
    token: (uid) => signIdToken(uid, { claims: { firebase: { identities: {}, sign_in_provider: 'anonymous' } } }),
  },
  // Algorithm and type.
  { name: 'unsigned (alg none)', token: (uid) => Promise.resolve(unsignedIdToken(uid)) },
  { name: 'typed as an access token (typ at+jwt)', token: (uid) => signIdToken(uid, { header: { typ: 'at+jwt' } }) },
  {
    name: 'signed with HS256 and the published certificate as secret',
    token: (uid) => signIdToken(uid, { header: { alg: 'HS256' }, key: publicKeyAsSecret('certificate') }),
  },
  {
    name: 'signed with HS256 and the public key as secret',
    token: (uid) => signIdToken(uid, { header: { alg: 'HS256' }, key: publicKeyAsSecret('spki') }),
  },
  { name: 'signed with RS512 by a published key', token: (uid) => signIdToken(uid, { header: { alg: 'RS512' } }) },
  { name: 'signed with PS256 by a published key', token: (uid) => signIdToken(uid, { header: { alg: 'PS256' } }) },
  // Key and signature.
  {
    name: 'with an unknown kid, though signed by a published key',
    token: (uid) => signIdToken(uid, { header: { kid: 'f'.repeat(40) } }),
  },
  { name: 'without kid', token: (uid) => signIdToken(uid, { header: { kid: undefined } }) },
  {
    name: 'signed by an unpublished key under a published kid',
    token: (uid) => signIdToken(uid, { key: unpublishedKey() }),
  },
  {
    name: 'signed by the other published key than its kid names',
    token: (uid) => signIdToken(uid, { key: testKey(1).privateKey }),
  },
  { name: 'with a tampered signature', token: async (uid) => withTamperedSignature(await signIdToken(uid)) },
  {
    name: 'with claims changed after signing (another user)',
    token: async (uid) => withTamperedClaims(await signIdToken(`${uid}-x`), { sub: uid, user_id: uid }),
  },
  { name: 'that is not a JWT', token: () => Promise.resolve('not-a-jwt') },
];

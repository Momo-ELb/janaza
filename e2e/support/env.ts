import { existsSync } from 'node:fs';
import path from 'node:path';

import type { PoolConfig } from 'pg';

// The tests use the credentials and host ports of the local stack (infra/.env, created by infra/bootstrap.sh).
// Variables already set in the environment win over the file. The host ports differ from StageKamp's (5432, 8080,
// 8090), so that both stacks run side by side.
const infraEnvFile = path.resolve(__dirname, '..', '..', 'infra', '.env');
if (existsSync(infraEnvFile)) process.loadEnvFile(infraEnvFile);

/** Backend under test: E2E_BASE_URL, or the host port Compose publishes it on (BACKEND_PORT). */
export const baseURL = process.env.E2E_BASE_URL ?? `http://127.0.0.1:${process.env.BACKEND_PORT ?? '8081'}`;

/** Fake FCM of the stack (e2e/fcm/), on the port Compose publishes on the host. */
export const fakeFcmURL = `http://127.0.0.1:${process.env.FAKE_FCM_PORT ?? '8091'}`;

/** Database of the stack, reached through the port Compose publishes on the host. */
export function databaseConfig(): PoolConfig {
  const password = process.env.POSTGRES_PASSWORD;
  if (!password) {
    throw new Error(
      `POSTGRES_PASSWORD is not set: start the stack with infra/bootstrap.sh --e2e (it creates ${infraEnvFile}).`,
    );
  }
  return {
    host: '127.0.0.1',
    port: Number(process.env.POSTGRES_PORT ?? 5433),
    database: process.env.POSTGRES_DB ?? 'janaza',
    user: process.env.POSTGRES_USER ?? 'janaza',
    password,
    max: 4,
  };
}

/**
 * The internal token of the public pages (M2-19 spec, section 7.1), written in infra/.env by infra/bootstrap.sh: the
 * header X-Janaza-Internal-Token of the internal routes /api/v1/internal. Never logged.
 */
export function internalToken(): string {
  const token = process.env.JANAZA_INTERNAL_TOKEN;
  if (!token) {
    throw new Error(
      `JANAZA_INTERNAL_TOKEN is not set: start the stack with infra/bootstrap.sh --e2e (it writes ${infraEnvFile}).`,
    );
  }
  return token;
}

/** The header of the internal routes, which the public pages (Astro) send: the internal token. Never logged. */
export function internalHeaders(): Record<string, string> {
  return { 'x-janaza-internal-token': internalToken() };
}

import type { APIRequestContext } from '@playwright/test';
import type { Pool } from 'pg';

import { currentDatabase, purgeE2eData } from '../support/db';
import { baseURL, databaseConfig } from '../support/env';
import { expect, test as setup } from '../support/fixtures';
import { API_DOCS, type OpenApiDocument } from '../support/openapi';

// The stack the run targets must be Janaza's before anything is deleted. A host port exported in the shell wins over
// infra/.env (support/env.ts): with StageKamp's (5432, 8080) exported, the run would otherwise clean StageKamp's
// database, which runs next to Janaza's on the same machine.
const JANAZA_API_TITLE = 'Janaza API';
const JANAZA_DATABASE = 'janaza';

/** The title of the OpenAPI document the backend publishes, if it publishes one. */
async function apiTitle(request: APIRequestContext): Promise<string | undefined> {
  const response = await request.get(API_DOCS);
  if (!response.ok()) return undefined;
  const document = (await response.json().catch(() => undefined)) as Partial<OpenApiDocument> | undefined;
  return document?.info?.title;
}

/** Throws, before anything is cleaned, unless both the backend and the database are Janaza's. */
async function refuseAnotherStack(request: APIRequestContext, db: Pool): Promise<void> {
  const title = await apiTitle(request);
  if (title !== JANAZA_API_TITLE) {
    throw new Error(
      `The backend on ${baseURL} is not Janaza's: its OpenAPI title (${API_DOCS}) is ${JSON.stringify(title ?? null)},` +
        ` not "${JANAZA_API_TITLE}". Check E2E_BASE_URL and BACKEND_PORT in this shell (StageKamp's backend is on` +
        ' 8080). Nothing was cleaned.',
    );
  }
  const { host, port, database: configured } = databaseConfig();
  const database = await currentDatabase(db);
  if (database !== JANAZA_DATABASE) {
    throw new Error(
      `The database on ${host}:${port} is "${database}", not "${JANAZA_DATABASE}" (configured: "${configured}"):` +
        " this is not Janaza's stack. Check POSTGRES_PORT and POSTGRES_DB in this shell (StageKamp's PostgreSQL is" +
        ' on 5432). Nothing was cleaned.',
    );
  }
}

setup("the stack is Janaza's, is up and holds no data from an interrupted run", async ({ request, db }) => {
  const health = await request.get('/actuator/health').catch((error: unknown) => {
    throw new Error(`No backend on ${baseURL}: start the stack with infra/bootstrap.sh --e2e, or set E2E_BASE_URL.`, {
      cause: error,
    });
  });
  await expect(health).toBeOK();
  await refuseAnotherStack(request, db);
  await purgeE2eData(db);
});

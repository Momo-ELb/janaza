import type { Pool, PoolClient } from 'pg';

// Test data in the database of the stack. Each test creates the data it needs and deletes it afterwards, whatever its
// outcome (support/fixtures.ts); each run first deletes what an interrupted run left (purgeE2eData). Every row the
// tests write is recognisable by one of the conventions below, so that the cleanup never touches other data and the
// tests pass on a database that already holds some.

/** Every name of a place or an organisation the tests write starts with this prefix (mosque, funeral home...). */
export const E2E_PREFIX = 'E2E ';

/**
 * Every deceased name the tests write starts with this marker (CLAUDE.md: fictitious data only; checked by
 * infra/ci/check-fictitious-names.sh). The e2e workflow fails when it shows up in the backend logs (N16).
 */
export const DECEASED_NAME_MARKER = 'Fictif ';

/**
 * Every Firebase UID the tests sign tokens for starts with this prefix. The e2e workflow fails when one shows up in the
 * backend logs (N16).
 */
export const E2E_UID_PREFIX = 'e2e-';

/** PostgreSQL's error code for a transaction aborted to break a deadlock. */
const DEADLOCK_DETECTED = '40P01';

// A cleanup that meets a scheduled job of the backend (expiry and purge, push sending) can deadlock, and PostgreSQL
// then aborts one of the two: when it is the cleanup, it runs again.
async function retryOnDeadlock(work: () => Promise<unknown>): Promise<void> {
  for (let attempt = 1; ; attempt++) {
    try {
      await work();
      return;
    } catch (error) {
      if (attempt === 3 || (error as { code?: unknown }).code !== DEADLOCK_DETECTED) throw error;
    }
  }
}

export async function inTransaction(db: Pool, work: (client: PoolClient) => Promise<void>): Promise<void> {
  await retryOnDeadlock(async () => {
    const client = await db.connect();
    try {
      await client.query('begin');
      await work(client);
      await client.query('commit');
    } catch (error) {
      await client.query('rollback');
      throw error;
    } finally {
      client.release();
    }
  });
}

/**
 * The statements that delete every row of the tests, by the conventions above, children before parents: the leftovers
 * of an interrupted run. Empty while the schema has no business table (sprint 1): each migration that adds a table the
 * tests write to adds its statement here, e.g. `delete from account where firebase_uid like 'e2e-%'` (M2-15).
 */
const LEFTOVER_CLEANUPS: { sql: string; params: unknown[] }[] = [];

/**
 * The statements that delete what the backend stores for some Firebase UIDs ($1, a text[]), children before parents.
 * Empty until the accounts exist, e.g. `delete from account where firebase_uid = any($1::text[])` (M2-15).
 */
const USER_CLEANUPS: string[] = [];

/**
 * Removes the data left by an interrupted run, in one transaction. Safe because runs do not overlap
 * (support/run-lock.ts).
 */
export async function purgeE2eData(db: Pool): Promise<void> {
  await inTransaction(db, async (client) => {
    for (const { sql, params } of LEFTOVER_CLEANUPS) await client.query(sql, params);
  }).catch((error: unknown) => {
    throw new Error('Cannot clean the test data of the database: is the stack up, and is infra/.env the current one?', {
      cause: error,
    });
  });
}

/** Deletes what the backend stores for these test users (their accounts and everything that hangs off them). */
export async function deleteUsers(db: Pool, uids: string[]): Promise<void> {
  if (uids.length === 0) return;
  await inTransaction(db, async (client) => {
    for (const sql of USER_CLEANUPS) await client.query(sql, [uids]);
  });
}

/** The name of the database the pool is connected to (`current_database()`). */
export async function currentDatabase(db: Pool): Promise<string> {
  const { rows } = await db.query<{ name: string }>('select current_database() as name');
  const [row] = rows;
  if (!row) throw new Error('select current_database() returned no row');
  return row.name;
}

/** The versions of the Flyway migrations applied successfully, in order ("1", "2"...). */
export async function appliedMigrations(db: Pool): Promise<string[]> {
  const { rows } = await db.query<{ version: string }>(
    'select version from flyway_schema_history where success and version is not null order by installed_rank',
  );
  return rows.map((row) => row.version);
}

/** The version of an extension installed in the database, if any. */
export async function extensionVersion(db: Pool, name: string): Promise<string | undefined> {
  const { rows } = await db.query<{ version: string }>(
    'select extversion as version from pg_extension where extname = $1',
    [name],
  );
  return rows[0]?.version;
}

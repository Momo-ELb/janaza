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

/** Every content key and cemetery key the tests write starts with this prefix (M2-13 spec, section 9). */
export const E2E_KEY_PREFIX = 'e2e-';

/**
 * Every checklist row the tests insert has a SHA-256 that starts with this prefix (M2-12 spec, section 7), in a region
 * without real content (support/checklists.ts).
 */
export const E2E_CHECKLIST_SHA_PREFIX = 'e2e0';

/**
 * Every report comment the tests send holds this marker (M2-14 spec, section 7). The e2e workflow fails when it shows up
 * in the backend logs: a comment is free text that may hold a name (N16, ADR 0003).
 */
export const E2E_COMMENT_MARKER = 'E2E-COMMENT-';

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
 * of an interrupted run. Each migration that adds a table the tests write to adds its statement here. The rows of
 * audit_log stay: they hold no value, and the table refuses to delete a row younger than 12 months (M2-15, V9).
 */
const LEFTOVER_CLEANUPS: { sql: string; params: unknown[] }[] = [
  // Internal notifications (V11) of the announcements of the test organizations: identifiers only, they would go with
  // their announcement or their organization (ON DELETE CASCADE), and are deleted first so that the cleanup does not
  // depend on it.
  {
    sql: `delete from internal_notification where organization_id in (select id from organization where name like $1)
            or announcement_id in (select id from announcement where organization_id in (select id from organization where name like $1)
            or mosque_id in (select id from organization where name like $1))`,
    params: [`${E2E_PREFIX}%`],
  },
  // Announcements (V10) of the test organizations, before their publishers, mosques and cemeteries; their reports go
  // with them (ON DELETE CASCADE).
  {
    sql: `delete from announcement where organization_id in (select id from organization where name like $1)
            or mosque_id in (select id from organization where name like $1) or burial_cemetery_key like $2`,
    params: [`${E2E_PREFIX}%`, `${E2E_KEY_PREFIX}%`],
  },
  // Reports (V6): those on a real entry of the directory hold the comment marker; those on the test entries would go
  // with them (ON DELETE CASCADE), and are deleted first so that the cleanup does not depend on it.
  {
    sql: `delete from report where comment like $1 or cemetery_key like $2
            or organization_id in (select id from organization where name like $3)`,
    params: [`%${E2E_COMMENT_MARKER}%`, `${E2E_KEY_PREFIX}%`, `${E2E_PREFIX}%`],
  },
  // Publishers (V9) of the test organizations, before them; then the test accounts, which unlinks the others.
  {
    sql: 'delete from publisher where organization_id in (select id from organization where name like $1)',
    params: [`${E2E_PREFIX}%`],
  },
  { sql: 'delete from account where firebase_uid like $1', params: [`${E2E_UID_PREFIX}%`] },
  // Cemeteries (V4) before the organizations that manage them, then the workers' sandbox communes (support/directory.ts).
  { sql: 'delete from cemetery where key like $1', params: [`${E2E_KEY_PREFIX}%`] },
  { sql: 'delete from organization where name like $1', params: [`${E2E_PREFIX}%`] },
  { sql: 'delete from commune where name_fr like $1', params: [`${E2E_PREFIX}%`] },
  // Checklists (V5) of the tests, in a region without real content.
  { sql: 'delete from checklist where sha256 like $1', params: [`${E2E_CHECKLIST_SHA_PREFIX}%`] },
];

/**
 * The statements that delete what the backend stores for some Firebase UIDs ($1, a text[]), children before parents.
 * Deleting an account unlinks its publisher rows (ON DELETE SET NULL, V9); the publishers go with their organization.
 */
const USER_CLEANUPS: string[] = ['delete from account where firebase_uid = any($1::text[])'];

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

/**
 * Makes the test user `uid` an admin, by SQL (M2-15 spec, section 8): the API never sets is_admin, and the server
 * command (AdminCommand) is not reachable from the tests. Test data only; the account is deleted with the test's users.
 */
export async function makeAdmin(db: Pool, uid: string): Promise<void> {
  if (!uid.startsWith(E2E_UID_PREFIX))
    throw new Error(`An admin of the tests has a UID that starts with ${E2E_UID_PREFIX}`);
  await db.query(
    `insert into account (firebase_uid, is_admin, last_active_on, created_at, updated_at)
     values ($1, true, (now() at time zone 'Europe/Brussels')::date, now(), now())
     on conflict (firebase_uid) do update set is_admin = true`,
    [uid],
  );
}

/** Records the test announcement of a publisher (E1) by SQL; POST /api/v1/publisher/announcements/test does it too (M2-17). */
export async function markTestAnnouncement(db: Pool, publisherId: string): Promise<void> {
  await db.query('update publisher set test_announcement_at = now() where id = $1', [publisherId]);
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

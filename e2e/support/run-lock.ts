import { readFileSync, writeFileSync } from 'node:fs';
import { hostname, tmpdir } from 'node:os';
import path from 'node:path';

import pg from 'pg';

import { resetBackendClock } from './clock';
import { baseURL, databaseConfig } from './env';
import { INVITATION_LIMIT_REFILL_MS } from './invitation-budget';
import { REPORT_LIMIT_REFILL_MS } from './report-budget';

// One e2e run at a time per database. Runs from two worktrees, or a local run during another one, would otherwise
// delete each other's data when purging leftovers: the rows of the test conventions, such as the accounts of the e2e-
// Firebase UIDs (support/db.ts, purgeE2eData).
// The run holds a PostgreSQL advisory lock on one connection of the runner process, from global setup to global
// teardown. A crashed run closes its connection, which releases the lock: the next run then purges its leftovers.

/** Advisory lock key (two int4): "JNZ" and "E2E" in hex. */
const LOCK = [0x4a4e5a, 0xe2e] as const;
const WAIT_MINUTES = 10;

// The rate limits of the report and invitation routes (support/report-budget.ts, support/invitation-budget.ts) are spent
// at the end of a run by the last project. Global teardown records when the run ended, one file per backend under test
// (host port), and the next run's global setup waits until the buckets have refilled. A run killed before its teardown
// records nothing: wait a minute before the next one.
const RUN_END_FILE = path.join(
  tmpdir(),
  `janaza-e2e-run-end-${new URL(baseURL).host.replace(/[^A-Za-z0-9]/g, '-')}.json`,
);
const REFILL_MS = Math.max(REPORT_LIMIT_REFILL_MS, INVITATION_LIMIT_REFILL_MS);

function recordRunEnd(): void {
  writeFileSync(RUN_END_FILE, JSON.stringify({ endedAt: Date.now() }));
}

/** Waits until the rate limits spent by the last run on this backend have refilled, if one ended less than a minute ago. */
async function waitForRateLimits(): Promise<void> {
  let endedAt: number;
  try {
    endedAt = (JSON.parse(readFileSync(RUN_END_FILE, 'utf8')) as { endedAt: number }).endedAt;
  } catch {
    return;
  }
  const wait = Math.min(REFILL_MS, endedAt + REFILL_MS - Date.now());
  if (wait <= 0) return;
  console.log(
    `Waiting ${Math.ceil(wait / 1_000)} s for the rate limits of the report and invitation routes to refill: the last` +
      ' run, less than a minute ago, spent them.',
  );
  await new Promise((resolve) => setTimeout(resolve, wait));
}

async function holder(client: pg.Client): Promise<string> {
  const { rows } = await client.query<{ name: string; since: Date }>(
    `select a.application_name as name, a.backend_start as since
     from pg_locks l join pg_stat_activity a on a.pid = l.pid
     where l.locktype = 'advisory' and l.granted and l.classid = $1 and l.objid = $2 and l.objsubid = 2`,
    [...LOCK],
  );
  const [row] = rows;
  return row ? `${row.name} (since ${row.since.toISOString()})` : 'an e2e run that has just finished';
}

export default async function globalSetup(): Promise<() => Promise<void>> {
  // Shown to a waiting run. PostgreSQL keeps 63 bytes: the checkout's folder name tells worktrees apart.
  const checkout = path.basename(path.resolve(__dirname, '..', '..'));
  const client = new pg.Client({
    ...databaseConfig(),
    application_name: `e2e ${checkout} pid ${process.pid} on ${hostname()}`.slice(0, 63),
  });
  await client.connect().catch((error: unknown) => {
    throw new Error(
      'Cannot connect to the database of the stack: start it with infra/bootstrap.sh --e2e (credentials: infra/.env).',
      {
        cause: error,
      },
    );
  });
  const { rows } = await client.query<{ locked: boolean }>('select pg_try_advisory_lock($1, $2) as locked', [...LOCK]);
  if (!rows[0]?.locked) {
    console.log(`Waiting for the end of another e2e run on this database: ${await holder(client)}`);
    await client.query(`set lock_timeout = '${WAIT_MINUTES}min'`);
    await client.query('select pg_advisory_lock($1, $2)', [...LOCK]).catch(async (error: unknown) => {
      const message = `Another e2e run has held the database for more than ${WAIT_MINUTES} minutes: ${await holder(client)}`;
      await client.end();
      throw new Error(message, { cause: error });
    });
  }
  await waitForRateLimits();
  // The time project sets the driven clock back to the real time after each of its files; a run interrupted in the middle
  // of one may have left it ahead (support/clock.ts). Only once the lock is held: never under another run.
  await resetBackendClock().catch((error: unknown) => {
    throw new Error(
      'Cannot set the driven clock of the backend back to the real time (PUT /api/v1/internal/test-clock): start the' +
        ' stack with infra/bootstrap.sh --e2e, whose backend runs in the e2e environment.',
      { cause: error },
    );
  });
  return async () => {
    recordRunEnd();
    await client.query('select pg_advisory_unlock($1, $2)', [...LOCK]);
    await client.end();
  };
}

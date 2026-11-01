import { test as base, expect } from '@playwright/test';
import pg from 'pg';

import { Checklists } from './checklists';
import { contractChecked } from './contract';
import { deleteUsers } from './db';
import { createSandbox, Directory, dropSandbox, type Sandbox, sandboxFor } from './directory';
import { databaseConfig } from './env';
import { signIdToken, testUid, type TokenOptions } from './firebase';
import { recordingInvitations } from './invitation-budget';
import { Portal } from './publishers';
import { recordingReports } from './report-budget';
import { nearBrusselsMidnight } from './time';

// Fixtures shared by the tests. Each fixture that writes test data deletes it after the test, whatever its outcome,
// so that tests pass in any order and on a database that already holds data. The business fixtures (seeded mosques,
// publishers, announcements) join here with their tables.

/** Test users signed in with Firebase: UIDs that start with e2e-, and ID tokens the e2e stack accepts. */
export class Users {
  private readonly created = new Set<string>();

  /** Every UID handed out, whether or not the backend stored something for it. */
  get uids(): string[] {
    return [...this.created];
  }

  /** A new Firebase UID (e2e- and a random UUID), padded with x up to `length`. */
  uid(length?: number): string {
    const uid = testUid(length);
    this.created.add(uid);
    return uid;
  }

  /** A valid ID token of a new user, unless the options make it otherwise. */
  token(options?: TokenOptions): Promise<string> {
    return signIdToken(this.uid(), options);
  }
}

interface WorkerFixtures {
  /** Connection pool to the database of the stack. */
  db: pg.Pool;
  /** The worker's own commune and search area (support/directory.ts). */
  sandbox: Sandbox;
}

interface TestFixtures {
  /** Test users; what the backend stores for them is deleted after the test, whatever its outcome. */
  users: Users;
  /** Organizations and cemeteries of the worker's sandbox, deleted after the test with their reports. */
  directory: Directory;
  /** Checklists of the test region, under a lock; deleted after the test (support/checklists.ts). */
  checklists: Checklists;
  /**
   * Admins, publishers and mosques of the publisher portal (support/publishers.ts): its users go with `users`, its
   * organizations, publishers and announcements with `directory`.
   */
  portal: Portal;
}

export const test = base.extend<TestFixtures, WorkerFixtures>({
  // Every answer of a documented operation is checked against /v3/api-docs before the test reads it, and no problem
  // may be cached (support/contract.ts). Each request to the report route and to the invitation route is recorded, so
  // that the next run waits for their rate limits to refill (support/report-budget.ts, support/invitation-budget.ts).
  request: async ({ request }, use) => {
    await use(recordingInvitations(recordingReports(contractChecked(request))));
  },
  db: [
    // eslint-disable-next-line no-empty-pattern -- Playwright needs the destructuring to read the fixture's dependencies.
    async ({}, use) => {
      const pool = new pg.Pool(databaseConfig());
      await use(pool);
      await pool.end();
    },
    { scope: 'worker' },
  ],
  sandbox: [
    async ({ db }, use, workerInfo) => {
      const sandbox = sandboxFor(workerInfo.parallelIndex);
      await createSandbox(db, sandbox);
      await use(sandbox);
      await dropSandbox(db, sandbox);
    },
    { scope: 'worker' },
  ],
  users: async ({ db }, use) => {
    const users = new Users();
    await use(users);
    await deleteUsers(db, users.uids);
  },
  directory: async ({ db, sandbox }, use) => {
    const directory = new Directory(db, sandbox);
    await use(directory);
    await directory.clean();
  },
  portal: async ({ request, db, users, directory }, use) => {
    await use(new Portal(request, db, users, directory));
  },
  checklists: async ({ db }, use) => {
    const checklists = new Checklists(db);
    try {
      await use(checklists);
    } finally {
      await checklists.clean();
    }
  },
});

/**
 * Skips the running test within a minute of midnight in Brussels: a date the test computes ("181 days ago") may then
 * differ by one day from the backend's, whose rules use the date in Brussels (S5 of M2-12). Never sleeps.
 */
export function skipNearBrusselsMidnight(): void {
  test.skip(
    nearBrusselsMidnight(),
    'within a minute of midnight in Brussels: the test and the backend may differ on the date',
  );
}

export { expect };

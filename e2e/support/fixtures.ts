import { test as base, expect } from '@playwright/test';
import pg from 'pg';

import { deleteUsers } from './db';
import { databaseConfig } from './env';
import { signIdToken, testUid, type TokenOptions } from './firebase';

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
}

interface TestFixtures {
  /** Test users; what the backend stores for them is deleted after the test, whatever its outcome. */
  users: Users;
}

export const test = base.extend<TestFixtures, WorkerFixtures>({
  db: [
    // eslint-disable-next-line no-empty-pattern -- Playwright needs the destructuring to read the fixture's dependencies.
    async ({}, use) => {
      const pool = new pg.Pool(databaseConfig());
      await use(pool);
      await pool.end();
    },
    { scope: 'worker' },
  ],
  users: async ({ db }, use) => {
    const users = new Users();
    await use(users);
    await deleteUsers(db, users.uids);
  },
});

export { expect };

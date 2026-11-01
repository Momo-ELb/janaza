import { defineConfig, devices } from '@playwright/test';

import { baseURL } from './support/env';

// End-to-end tests against the full stack, never against mocks. Start it with infra/bootstrap.sh --e2e: the e2e
// variant also serves the test-only Firebase keys (e2e/firebase/) that the tests sign their ID tokens with, and runs
// the fake FCM (e2e/fcm/).
//   npm test               all projects
//   npm run test:api       API only (no browser)
//   npm run test:browser   Chromium
// Each of them ends with the last project (tests/last/), the teardown of setup.
// E2E_BASE_URL points them at another backend (default http://127.0.0.1:8081, the BACKEND_PORT of infra/.env).
// Test data goes to the stack's database, with the credentials of infra/.env. One run at a time per database:
// a second run waits for the first one (support/run-lock.ts).
export default defineConfig({
  testDir: './tests',
  globalSetup: './support/run-lock.ts',
  fullyParallel: true,
  forbidOnly: !!process.env.CI,
  retries: process.env.CI ? 1 : 0,
  workers: process.env.CI ? 2 : undefined,
  reporter: process.env.CI
    ? [['github'], ['list'], ['html', { open: 'never' }]]
    : [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL,
    trace: 'retain-on-failure',
  },
  projects: [
    // Checks that the stack is up and removes the data of an interrupted run.
    { name: 'setup', testMatch: 'global.setup.ts', teardown: 'last' },
    { name: 'api', testDir: './tests/api', dependencies: ['setup'] },
    {
      name: 'browser',
      testDir: './tests/browser',
      dependencies: ['setup'],
      use: { ...devices['Desktop Chrome'] },
    },
    // Runs once the projects that depend on setup are done, whatever their results: the tests that spend a resource the
    // whole run shares, such as the rate limits of the report route and of the invitation route
    // (support/report-budget.ts, support/invitation-budget.ts), and the checks that look back on the whole run.
    { name: 'last', testDir: './tests/last' },
  ],
});

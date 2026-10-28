import { appliedMigrations, extensionVersion } from '../../support/db';
import { expect, test } from '../../support/fixtures';

// Smoke test of the stack (M2-08): the backend is up and ready, on the database that Flyway migrated.
test.describe('Actuator health', () => {
  test('reports the backend UP', async ({ request }) => {
    const response = await request.get('/actuator/health');

    await expect(response).toBeOK();
    expect(await response.json()).toMatchObject({ status: 'UP' });
  });

  // The Compose healthcheck uses the readiness probe.
  for (const probe of ['liveness', 'readiness']) {
    test(`reports the ${probe} probe UP`, async ({ request }) => {
      const response = await request.get(`/actuator/health/${probe}`);

      await expect(response).toBeOK();
      expect(await response.json()).toEqual({ status: 'UP' });
    });
  }

  test('exposes no actuator endpoint but health', async ({ request }) => {
    for (const endpoint of ['env', 'beans', 'configprops', 'heapdump', 'loggers', 'mappings', 'metrics']) {
      await test.step(endpoint, async () => {
        const response = await request.get(`/actuator/${endpoint}`);

        expect(response.status(), await response.text()).toBe(404);
      });
    }
  });
});

test.describe('Database of the stack', () => {
  test('is migrated by Flyway, with PostGIS enabled', async ({ db }) => {
    expect(await appliedMigrations(db)).toContain('1');
    expect(await extensionVersion(db, 'postgis')).toMatch(/^3\.6\./);
  });
});

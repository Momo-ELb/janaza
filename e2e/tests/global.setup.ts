import { purgeE2eData } from '../support/db';
import { baseURL } from '../support/env';
import { expect, test as setup } from '../support/fixtures';

setup('the stack is up and holds no data from an interrupted run', async ({ request, db }) => {
  const health = await request.get('/actuator/health').catch((error: unknown) => {
    throw new Error(`No backend on ${baseURL}: start the stack with infra/bootstrap.sh --e2e, or set E2E_BASE_URL.`, {
      cause: error,
    });
  });
  await expect(health).toBeOK();
  await purgeE2eData(db);
});

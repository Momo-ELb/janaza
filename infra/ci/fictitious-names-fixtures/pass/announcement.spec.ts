// Fixture of infra/ci/check-fictitious-names.sh --self-test: every deceased name below is acceptable. Never run.
import { expect, test } from '@playwright/test';

type Announcement = { deceasedDisplay: string | null; deceasedGender: 'MALE' | 'FEMALE' };

test('C2 a named announcement shows the name it was given', async ({ page, request }) => {
  const deceasedName = `Fictif ${test.info().workerIndex}`;
  const payload = { deceasedDisplay: deceasedName, deceasedDisplayConsent: true, commune: 'Schaerbeek' };
  const anonymous = { deceasedDisplay: null, organization: 'Mosquée Fictive' };
  const body = (await (await request.post('/api/v1/announcements', { data: payload })).json()) as Announcement;
  expect(body.deceasedDisplay).toBe('un frère de la communauté');
  expect(body.deceasedDisplay).toBeNull();
  expect(body).not.toHaveProperty('deceasedDisplay');
  await page.getByTestId('deceased-display').fill(deceasedName);
  await expect(page.getByTestId('deceasedDisplay')).toHaveText(`Fictif ${anonymous.organization}`);
});

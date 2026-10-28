// Fixture of infra/ci/check-fictitious-names.sh --self-test: every deceased name below is acceptable, and the other
// literals (labels, messages, gender, field names) are not deceased names. Never run.
import { expect, test } from '@playwright/test';

import fr from '../../support/i18n/fr.json';
import { DECEASED_NAME_MARKER } from '../../support/db';

type Announcement = { deceasedDisplay: string | null; deceasedGender: 'MALE' | 'FEMALE' };

async function fillForm(page: Page, deceasedName: string, commune = 'Evere'): Promise<void> {
  await page.getByLabel('Nom du défunt').fill(deceasedName);
  await page.getByLabel('Commune').fill(commune);
}

test('C2 a named announcement shows the name it was given', async ({ page, request }) => {
  const deceasedName = `Fictif ${test.info().workerIndex}`;
  const named = test.info().retry === 0;
  const payload = { deceasedDisplay: deceasedName, deceasedDisplayConsent: true, commune: 'Schaerbeek' };
  const anonymous = { deceasedDisplay: null, organization: 'Mosquée Fictive' };
  const markerName = { deceasedDisplay: `${DECEASED_NAME_MARKER}${test.info().workerIndex}` };
  const conditional = { deceasedDisplay: named ? `Fictif ${test.info().retry}` : null };
  const body = (await (await request.post('/api/v1/announcements', { data: payload })).json()) as Announcement;
  const shown = named ? body.deceasedDisplay : 'Anonyme';
  expect(body.deceasedDisplay).toBe('un frère de la communauté');
  expect(body.deceasedDisplay).toBeNull();
  expect(body).not.toHaveProperty('deceasedDisplay');
  expect(problem.errors).toContainEqual({ parameter: 'deceasedDisplay', message: 'must not contain digits' });
  expect(schema.properties.deceasedDisplay.type).toBe('string');
  await fillForm(page, deceasedName);
  await page.getByTestId('deceased-display').fill(deceasedName);
  await page.getByLabel(fr.announcement.deceasedDisplay).fill(deceasedName);
  await page.getByLabel('Genre du défunt').selectOption('FEMALE');
  await page.getByTestId('deceased-gender').selectOption('MALE');
  await expect(page.getByTestId('deceased-name-error')).toHaveText('Le nom ne doit pas contenir de chiffres');
  await expect(page.getByTestId('deceasedDisplay')).toHaveText(`Fictif ${anonymous.organization}`);
  await expect(page.getByLabel('Nom du défunt')).toHaveValue('');
});

// Fixture of infra/ci/check-fictitious-names.sh --self-test: the checker must report every line that holds the
// unmarked test name, and no other line. Never run.
import { expect, test } from '@playwright/test';

test('C2 a named announcement shows the name it was given', async ({ page }) => {
  const deceasedName = 'Sans Marqueur';
  const payload = { deceasedDisplay: "Sans Marqueur", commune: 'Schaerbeek' };
  const templated = { deceasedDisplay: `${payload.commune} Sans Marqueur` };
  const typed: { deceasedDisplay: string } = { deceasedDisplay: 'Sans Marqueur' };
  expect(templated.deceasedDisplay).toBe('Sans Marqueur');
  await expect(page.getByTestId('deceasedDisplay')).toHaveText('Sans Marqueur');
  await page.getByTestId('deceasedName').fill('Sans Marqueur');
  if (typed.deceasedDisplay === 'Sans Marqueur') throw new Error(deceasedName);
});

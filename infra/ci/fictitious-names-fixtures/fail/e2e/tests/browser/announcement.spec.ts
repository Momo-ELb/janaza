// Fixture of infra/ci/check-fictitious-names.sh --self-test: the checker must report every line that holds the
// unmarked test name, and no other line. Never run.
import { expect, test } from '@playwright/test';

test('C2 a named announcement shows the name it was given', async ({ page, request }) => {
  const deceasedName = 'Sans Marqueur';
  const payload = { deceasedDisplay: "Sans Marqueur", commune: 'Schaerbeek' };
  const templated = { deceasedDisplay: `${payload.commune} Sans Marqueur` };
  const typed: { deceasedDisplay: string } = { deceasedDisplay: 'Sans Marqueur' };
  const named = test.info().retry === 0;
  const ternary = { deceasedDisplay: named ? 'Sans Marqueur' : null };
  const elseBranch = { deceasedDisplay: named ? null : 'Sans Marqueur' };
  const multiline = {
    deceasedDisplay: named
      ? 'Sans Marqueur'
      : null,
  };
  const fallback = { deceasedDisplay: payload.commune ?? 'Sans Marqueur' };
  const deceasedDisplayName = 'Sans Marqueur';
  const DECEASED_NAME_MARKER = 'Sans Marqueur ';
  const body = (await (await request.post('/api/v1/announcements', { data: payload })).json()) as Record<string, string>;
  expect(templated.deceasedDisplay).toBe('Sans Marqueur');
  expect(body.deceasedDisplay, 'C2 the name given').toBe('Sans Marqueur');
  expect(body['deceasedDisplay']).not.toBe('Sans Marqueur');
  expect.soft(body.deceasedDisplay).toEqual('Sans Marqueur');
  expect(body).toHaveProperty('deceasedDisplay', 'Sans Marqueur');
  expect(body).toMatchObject({ deceasedDisplay: 'Sans Marqueur' });
  assert.strictEqual(body.deceasedDisplay, 'Sans Marqueur');
  await expect(page.getByTestId('deceasedDisplay')).toHaveText('Sans Marqueur');
  await page.getByTestId('deceasedName').fill('Sans Marqueur');
  await page.getByTestId('deceased-name').fill('Sans Marqueur');
  await page.getByLabel('Nom du défunt').fill('Sans Marqueur');
  await page.getByLabel(/nom du défunt/i).first().fill('Sans Marqueur');
  await page.getByRole('textbox', { name: 'Naam van de overledene' }).pressSequentially('Sans Marqueur');
  await page.getByPlaceholder('Deceased name').fill('Sans Marqueur');
  await page.locator('[data-testid="deceased-display-name"] input').fill('Sans Marqueur');
  await page.fill('#deceasedName', 'Sans Marqueur');
  await expect(page.getByLabel('Nom du défunt')).toHaveValue('Sans Marqueur');
  const form = new FormData();
  form.append('deceasedDisplay', 'Sans Marqueur');
  await db.query(`UPDATE announcement SET deceased_display = 'Sans Marqueur' WHERE id = $1`, [body.id]);
  if (typed.deceasedDisplay === 'Sans Marqueur') throw new Error(deceasedName);
});

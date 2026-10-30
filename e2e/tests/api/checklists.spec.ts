import { existsSync, readFileSync } from 'node:fs';
import path from 'node:path';

import type { APIRequestContext, APIResponse } from '@playwright/test';
import type { Pool } from 'pg';

import { expectInvalidParameter, expectProblem, getJson, type Problem } from '../../support/api';
import {
  checklist,
  CHECKLISTS,
  type Destination,
  FUNERAL_HOME_REVIEWER,
  MOSQUE_REVIEWER,
  step,
  type StoredReviewer,
  summary,
  TEST_REGION,
} from '../../support/checklists';
import {
  type ChecklistView,
  expectNotCached,
  expectRevalidatable,
  expectRevalidation,
  type Language,
  type Reviewer,
  type Text,
} from '../../support/content-api';
import { contentCemetery, contentOrganization, daysAgo, localized, reviewed, toReview } from '../../support/directory';
import { expect, skipNearBrusselsMidnight, test } from '../../support/fixtures';
import { todayInBrussels } from '../../support/time';

// GET /api/v1/checklists/{region}/{destination} (M2-12, A1, A2, A4 to A6, N10, N11). The checklists of the tests are
// inserted in SQL in Wallonia, as the import stores them (support/checklists.ts); the e2e stack serves drafts.

function checklistPath(destination: Destination, region = TEST_REGION): string {
  return `${CHECKLISTS}/${region}/${destination}`;
}

function getChecklist(request: APIRequestContext, destination: Destination, lang: Language): Promise<ChecklistView> {
  return getJson<ChecklistView>(request, checklistPath(destination), { lang });
}

/** Every text of an answer ({ text, lang }), wherever it is. */
function textsOf(value: unknown): Text[] {
  if (Array.isArray(value)) return value.flatMap(textsOf);
  if (value === null || typeof value !== 'object') return [];
  const object = value as Record<string, unknown>;
  if (typeof object.text === 'string' && typeof object.lang === 'string') return [object as unknown as Text];
  return Object.values(object).flatMap(textsOf);
}

/** A reviewer as the API writes it (camelCase): named only when the file says name_public: true. */
function reviewerView({ id, type, name, name_public, reviewed_at }: StoredReviewer): Reviewer {
  return { id, type, name: name_public === true ? name : null, reviewedAt: reviewed_at };
}

/** The reviewers of the tests' checklists, as the API writes them: neither has agreed to be named. */
const REVIEWERS = [FUNERAL_HOME_REVIEWER, MOSQUE_REVIEWER].map(reviewerView);

/** Every French text of a stored checklist reviewed in Dutch ("NL " and the French text). */
function reviewedInDutch<T>(value: T): T {
  if (Array.isArray(value)) return value.map(reviewedInDutch) as T;
  if (value === null || typeof value !== 'object') return value;
  const object = value as Record<string, unknown>;
  if (typeof object.fr === 'string' && 'nl' in object) return { ...object, nl: reviewed(`NL ${object.fr}`) } as T;
  return Object.fromEntries(Object.entries(object).map(([name, field]) => [name, reviewedInDutch(field)])) as T;
}

const NOT_FOUND = 'No checklist for this region and destination';

async function expectChecklistNotFound(response: APIResponse): Promise<Problem> {
  const problem = await expectProblem(response, { status: 404, type: '/problems/not-found', title: 'Not found' });
  expect(problem.detail).toBe(NOT_FOUND);
  expectNotCached(response);
  return problem;
}

test.describe('GET /api/v1/checklists/{region}/{destination} (M2-12)', () => {
  test('serves the language asked when a translation is reviewed, French otherwise, and says so (S3, S4, S7, S10)', async ({
    request,
    checklists,
    db,
  }) => {
    const consulate = await contentOrganization(db, { type: 'CONSULATE' });
    const cemetery = await contentCemetery(db);
    const today = todayInBrussels();
    await checklists.insert(
      checklist('BURIAL_BE', {
        steps: [
          step('constat-fictif', {
            moment: 'NOW',
            death_places: ['HOME', 'OTHER'],
            title: localized('Faire constater le décès', { nl: reviewed('Het overlijden laten vaststellen') }),
            details: localized('Un détail fictif', { nl: reviewed('Een fictief detail') }),
            // A draft translation is never served, in no environment (ADR 0008).
            who: localized('Un médecin fictif', { nl: toReview('Een fictieve arts') }),
            where: localized('Au domicile fictif'),
            duration: localized('Une heure fictive'),
            cost: { kind: 'RANGE', min_eur: 0, max_eur: 100, note: localized('Un coût fictif') },
            calls: [
              { kind: 'FUNERAL_HOME' },
              { kind: 'CONSULATE', key: consulate.key },
              { kind: 'CEMETERY', key: cemetery.key },
            ],
            to_verify: { ask: { kind: 'COMMUNE' } },
          }),
          step('declaration-fictive', { moment: 'WITHIN_24H' }),
        ],
      }),
      { revision: 3 },
    );

    const view = await getChecklist(request, 'BURIAL_BE', 'NL');

    expect(view).toMatchObject({
      region: TEST_REGION,
      destination: 'BURIAL_BE',
      revision: 3,
      status: 'PUBLISHED',
      lang: 'NL',
      fallback: true,
      reviewers: REVIEWERS,
      oldestVerifiedAt: today,
      stale: false,
      comparison: null,
    });
    expect(
      view.steps.map((answer) => answer.id),
      'steps in the order of the file',
    ).toEqual(['constat-fictif', 'declaration-fictive']);
    expect(view.steps[0]).toEqual({
      id: 'constat-fictif',
      moment: 'NOW',
      deathPlaces: ['HOME', 'OTHER'],
      title: { text: 'Het overlijden laten vaststellen', lang: 'NL' },
      details: { text: 'Een fictief detail', lang: 'NL' },
      who: { text: 'Un médecin fictif', lang: 'FR' },
      where: { text: 'Au domicile fictif', lang: 'FR' },
      documents: [{ role: 'BRING', text: { text: 'Un document fictif', lang: 'FR' } }],
      cost: { kind: 'RANGE', minEur: 0, maxEur: 100, note: { text: 'Un coût fictif', lang: 'FR' } },
      duration: { text: 'Une heure fictive', lang: 'FR' },
      calls: [
        { kind: 'FUNERAL_HOME', organizationId: null, cemeteryKey: null },
        { kind: 'CONSULATE', organizationId: consulate.id, cemeteryKey: null },
        { kind: 'CEMETERY', organizationId: null, cemeteryKey: cemetery.key },
      ],
      sources: [{ label: 'Source fictive des tests E2E', url: 'https://www.example.org/e2e' }],
      verifiedAt: today,
      stale: false,
      toVerify: { ask: { kind: 'COMMUNE', organizationId: null, cemeteryKey: null } },
      reviewedBy: [FUNERAL_HOME_REVIEWER.id, MOSQUE_REVIEWER.id],
    });
    expect(view.steps[1], 'a step without places of death applies to all of them').toMatchObject({
      deathPlaces: ['HOSPITAL', 'HOME', 'OTHER'],
      details: null,
      where: null,
      duration: null,
      calls: [],
      toVerify: null,
    });
    expect(view.summary).toMatchObject({
      delay: { text: { text: 'Délai fictif BURIAL_BE', lang: 'FR' }, verifiedAt: today, stale: false, toVerify: null },
      cost: { cost: { kind: 'RANGE', minEur: 100, maxEur: 900 } },
      attendance: { toVerify: { ask: { kind: 'MOSQUE', organizationId: null, cemeteryKey: null } } },
      reviewedBy: [FUNERAL_HOME_REVIEWER.id, MOSQUE_REVIEWER.id],
    });

    await test.step('lang=FR: every text in French, never a fallback', async () => {
      const french = await getChecklist(request, 'BURIAL_BE', 'FR');

      expect(french).toMatchObject({ lang: 'FR', fallback: false });
      expect(french.steps[0]?.title).toEqual({ text: 'Faire constater le décès', lang: 'FR' });
      expect(new Set(textsOf(french).map((text) => text.lang))).toEqual(new Set(['FR']));
    });

    await test.step('lang=AR: no Arabic text is reviewed, so French with fallback', async () => {
      const arabic = await getChecklist(request, 'BURIAL_BE', 'AR');

      expect(arabic).toMatchObject({ lang: 'AR', fallback: true });
      expect(new Set(textsOf(arabic).map((text) => text.lang))).toEqual(new Set(['FR']));
    });
  });

  test('has no fallback when every text of the answer is reviewed in the language asked (S4)', async ({
    request,
    checklists,
  }) => {
    await checklists.insert(reviewedInDutch(checklist('REPATRIATION_MA')));

    const view = await getChecklist(request, 'REPATRIATION_MA', 'NL');

    expect(view.fallback).toBe(false);
    const texts = textsOf(view);
    expect(texts.length).toBeGreaterThan(5);
    for (const text of texts) expect(text).toEqual({ text: expect.stringMatching(/^NL /), lang: 'NL' });
  });

  test('marks the rules verified more than 180 days ago as stale, and the checklist with them (S5, S6, N10)', async ({
    request,
    checklists,
  }) => {
    skipNearBrusselsMidnight();
    await checklists.insert(
      checklist('BURIAL_BE', {
        summary: summary('ancien', daysAgo(200)),
        steps: [
          step('verifiee-aujourdhui'),
          step('verifiee-il-y-a-180-jours', { verified_at: daysAgo(180) }),
          step('verifiee-il-y-a-181-jours', { verified_at: daysAgo(181) }),
        ],
      }),
    );

    const view = await getChecklist(request, 'BURIAL_BE', 'FR');

    expect(view.steps.map(({ id, verifiedAt, stale }) => ({ id, verifiedAt, stale }))).toEqual([
      { id: 'verifiee-aujourdhui', verifiedAt: todayInBrussels(), stale: false },
      { id: 'verifiee-il-y-a-180-jours', verifiedAt: daysAgo(180), stale: false },
      { id: 'verifiee-il-y-a-181-jours', verifiedAt: daysAgo(181), stale: true },
    ]);
    expect(view.summary?.delay).toMatchObject({ verifiedAt: daysAgo(200), stale: true });
    expect(view.summary?.cost).toMatchObject({ verifiedAt: daysAgo(200), stale: true });
    expect(view).toMatchObject({ oldestVerifiedAt: daysAgo(200), stale: true });
  });

  test('is not stale when its oldest rule is 180 days old (S6)', async ({ request, checklists }) => {
    skipNearBrusselsMidnight();
    await checklists.insert(
      checklist('REPATRIATION_TR', {
        summary: summary('recent', daysAgo(10)),
        steps: [step('etape-a-180-jours', { verified_at: daysAgo(180) }), step('etape-du-jour')],
      }),
    );

    const view = await getChecklist(request, 'REPATRIATION_TR', 'FR');

    expect(view).toMatchObject({ oldestVerifiedAt: daysAgo(180), stale: false });
  });

  test('serves the DRAFT and IN_REVIEW checklists with their status: the e2e stack serves drafts (S1)', async ({
    request,
    checklists,
  }) => {
    await checklists.insert(checklist('REPATRIATION_MA', { status: 'DRAFT' }));
    await checklists.insert(checklist('REPATRIATION_TR', { status: 'IN_REVIEW' }), { revision: 2 });

    expect(await getChecklist(request, 'REPATRIATION_MA', 'FR')).toMatchObject({ status: 'DRAFT', revision: 1 });
    expect(await getChecklist(request, 'REPATRIATION_TR', 'FR')).toMatchObject({ status: 'IN_REVIEW', revision: 2 });
  });

  test('answers the same not-found problem for an absent and a withdrawn checklist, never cached (S2)', async ({
    request,
    checklists,
  }) => {
    await checklists.insert(checklist('REPATRIATION_OTHER'), { withdrawn: true });

    const withdrawn = await expectChecklistNotFound(
      await request.get(checklistPath('REPATRIATION_OTHER'), { params: { lang: 'FR' } }),
    );
    const absent = await expectChecklistNotFound(
      await request.get(checklistPath('BURIAL_BE'), { params: { lang: 'FR' } }),
    );

    expect(withdrawn).toEqual({ ...absent, instance: checklistPath('REPATRIATION_OTHER') });
    expect(absent.instance).toBe(checklistPath('BURIAL_BE'));
  });

  test('compares the other servable destinations of the region for UNDECIDED, in a fixed order (S8, A6, N12)', async ({
    request,
    checklists,
  }) => {
    // The UNDECIDED checklist is reviewed in Dutch: a French text of the comparison alone makes the fallback (S4).
    await checklists.insert(reviewedInDutch(checklist('UNDECIDED')));
    await checklists.insert(checklist('REPATRIATION_TR'), { revision: 4 });
    await checklists.insert(checklist('BURIAL_BE', { status: 'DRAFT' }), { revision: 2 });
    await checklists.insert(checklist('REPATRIATION_MA'), { withdrawn: true });

    const view = await getChecklist(request, 'UNDECIDED', 'NL');

    expect(view).toMatchObject({ destination: 'UNDECIDED', summary: null, fallback: true });
    expect(
      view.comparison?.map(({ destination, revision, status, reviewers }) => ({
        destination,
        revision,
        status,
        reviewers,
      })),
    ).toEqual([
      { destination: 'BURIAL_BE', revision: 2, status: 'DRAFT', reviewers: REVIEWERS },
      { destination: 'REPATRIATION_TR', revision: 4, status: 'PUBLISHED', reviewers: REVIEWERS },
    ]);
    expect(view.comparison?.[1]?.summary).toMatchObject({
      delay: { text: { text: 'Délai fictif REPATRIATION_TR', lang: 'FR' }, stale: false },
      cost: {
        cost: { kind: 'RANGE', minEur: 100, maxEur: 900, note: { text: 'Coût fictif REPATRIATION_TR', lang: 'FR' } },
      },
      documents: { items: [{ role: 'RECEIVE', text: { text: 'Document fictif REPATRIATION_TR', lang: 'FR' } }] },
      attendance: { text: { text: 'Présence fictive REPATRIATION_TR', lang: 'FR' } },
    });
    expect(
      textsOf(view.steps).every((text) => text.lang === 'NL'),
      'the steps of UNDECIDED are in Dutch',
    ).toBe(true);
  });

  test('names a reviewer only with its written consent (name_public), in the comparison too (S7, N11)', async ({
    request,
    checklists,
  }) => {
    const named: StoredReviewer = {
      id: 'pf-fictif-nommee',
      type: 'FUNERAL_HOME',
      name: 'Pompes funèbres Fictives Nommées',
      name_public: true,
      reviewed_at: '2026-10-21',
    };
    const refused: StoredReviewer = {
      id: 'mosquee-fictive-discrete',
      type: 'MOSQUE',
      name: 'Mosquée Fictive Discrète',
      name_public: false,
      reviewed_at: '2026-10-23',
    };
    // No name_public at all: not named either.
    const silent: StoredReviewer = {
      id: 'association-fictive-muette',
      type: 'OTHER',
      name: 'Association Fictive Muette',
      reviewed_at: '2026-10-24',
    };
    const reviewers = [named, refused, silent];
    const reviewedBy = reviewers.map((reviewer) => reviewer.id);
    await checklists.insert(
      checklist('BURIAL_BE', {
        reviewers,
        summary: { ...summary('BURIAL_BE'), reviewed_by: reviewedBy },
        steps: [step('etape-relue', { reviewed_by: reviewedBy })],
      }),
    );
    await checklists.insert(checklist('UNDECIDED', { reviewers: [silent, named] }));

    const response = await request.get(checklistPath('BURIAL_BE'), { params: { lang: 'FR' } });
    expect(response.status(), await response.text()).toBe(200);
    const view = (await response.json()) as ChecklistView;

    expect(view.reviewers).toEqual([
      { id: named.id, type: 'FUNERAL_HOME', name: 'Pompes funèbres Fictives Nommées', reviewedAt: '2026-10-21' },
      { id: refused.id, type: 'MOSQUE', name: null, reviewedAt: '2026-10-23' },
      { id: silent.id, type: 'OTHER', name: null, reviewedAt: '2026-10-24' },
    ]);
    expect(view.steps[0]?.reviewedBy, 'the steps cite the review sessions by id').toEqual(reviewedBy);
    expect(view.summary?.reviewedBy).toEqual(reviewedBy);
    const body = await response.text();
    expect(body, 'a partner that did not agree is named nowhere').not.toContain(refused.name);
    expect(body).not.toContain(silent.name);

    await test.step('UNDECIDED: its own reviewers, and those of the destination it compares', async () => {
      const undecided = await getChecklist(request, 'UNDECIDED', 'FR');

      expect(undecided.reviewers).toEqual([silent, named].map(reviewerView));
      expect(undecided.comparison?.map((compared) => compared.reviewers)).toEqual([reviewers.map(reviewerView)]);
      expect(JSON.stringify(undecided)).not.toContain(refused.name);
      expect(JSON.stringify(undecided)).not.toContain(silent.name);
    });
  });

  test('compares nothing for UNDECIDED when the region has no other destination (S8)', async ({
    request,
    checklists,
  }) => {
    await checklists.insert(checklist('UNDECIDED'));

    const view = await getChecklist(request, 'UNDECIDED', 'FR');

    expect(view).toMatchObject({ summary: null, comparison: [], fallback: false });
  });

  test('revalidates with its ETag: 304 on If-None-Match, another ETag per language, HEAD like GET (N4)', async ({
    request,
    checklists,
  }) => {
    await checklists.insert(
      checklist('BURIAL_BE', { steps: [step('etape', { title: localized('Titre', { nl: reviewed('Titel') }) })] }),
    );

    const french = await expectRevalidation(request, checklistPath('BURIAL_BE'), { lang: 'FR' });
    const dutch = await expectRevalidation(request, checklistPath('BURIAL_BE'), { lang: 'NL' });
    expect(dutch, 'the language is in the URL: another body, another ETag').not.toBe(french);

    await test.step('an ETag of another language is not current', async () => {
      const response = await request.get(checklistPath('BURIAL_BE'), {
        params: { lang: 'NL' },
        headers: { 'if-none-match': french },
      });

      expect(response.status()).toBe(200);
      expect(expectRevalidatable(response)).toBe(dutch);
    });

    await test.step('HEAD: the headers of GET, without a body', async () => {
      const response = await request.head(checklistPath('BURIAL_BE'), { params: { lang: 'FR' } });

      expect(response.status()).toBe(200);
      expect(response.headers()['content-type']).toBe('application/json');
      expect(expectRevalidatable(response)).toBe(french);
      expect(await response.text()).toBe('');
    });
  });

  test('refuses a missing or unknown lang, region or destination with invalid-parameter, never cached', async ({
    request,
  }) => {
    const cases: { name: string; path: string; params: Record<string, string>; parameter: string; message: string }[] =
      [
        { name: 'no lang', path: checklistPath('BURIAL_BE'), params: {}, parameter: 'lang', message: 'is required' },
        {
          name: 'lang=EN',
          path: checklistPath('BURIAL_BE'),
          params: { lang: 'EN' },
          parameter: 'lang',
          message: 'must be one of FR, NL, AR, TR',
        },
        {
          name: 'lang=fr',
          path: checklistPath('BURIAL_BE'),
          params: { lang: 'fr' },
          parameter: 'lang',
          message: 'must be one of FR, NL, AR, TR',
        },
        {
          name: 'region=XX',
          path: `${CHECKLISTS}/XX/BURIAL_BE`,
          params: { lang: 'FR' },
          parameter: 'region',
          message: 'must be one of BRUSSELS, FLANDERS, WALLONIA',
        },
        {
          name: 'destination=XX',
          path: `${CHECKLISTS}/${TEST_REGION}/XX`,
          params: { lang: 'FR' },
          parameter: 'destination',
          message: 'must be one of BURIAL_BE, REPATRIATION_MA, REPATRIATION_TR, REPATRIATION_OTHER, UNDECIDED',
        },
      ];
    for (const { name, path: url, params, parameter, message } of cases) {
      await test.step(name, async () => {
        const response = await request.get(url, { params });

        await expectInvalidParameter(response, parameter, message);
        expectNotCached(response);
      });
    }
  });
});

// The checklists of the repository, imported at startup (M1-01, ADR 0006): the e2e stack serves the drafts.
test.describe('Checklists of the repository', () => {
  const file = path.resolve(__dirname, '..', '..', '..', 'content', 'checklists', 'bxl-inhumation.yaml');
  const relativePath = 'checklists/bxl-inhumation.yaml';

  /** The status written in the file (`status: DRAFT`). */
  function fileStatus(): string {
    const status = /^status: ([A-Z_]+)\s*$/m.exec(readFileSync(file, 'utf8'))?.[1];
    if (status === undefined) throw new Error(`No status line in ${file}`);
    return status;
  }

  async function lastImport(db: Pool): Promise<{ revision: number; stepIds: string[] }> {
    const { rows } = await db.query<{ revision: number; stepIds: string[] }>(
      `select c.revision, array(select s ->> 'id' from jsonb_array_elements(c.content -> 'steps') s) as "stepIds"
       from checklist c where c.region = 'BRUSSELS' and c.destination = 'BURIAL_BE' and c.withdrawn_at is null`,
    );
    const [row] = rows;
    if (!row) throw new Error(`No active BRUSSELS BURIAL_BE checklist: ${relativePath} was not imported`);
    return row;
  }

  test.beforeEach(() => {
    // eslint-disable-next-line playwright/no-skipped-test -- M2-12 spec, section 7: ignored until the file exists.
    test.skip(!existsSync(file), `${relativePath} does not exist yet (M1-01)`);
  });

  test('serves bxl-inhumation.yaml for BRUSSELS BURIAL_BE, with the status of the file (M1-01)', async ({
    request,
    db,
  }) => {
    const { revision, stepIds } = await lastImport(db);

    const view = await getJson<ChecklistView>(request, `${CHECKLISTS}/BRUSSELS/BURIAL_BE`, { lang: 'FR' });

    expect(view).toMatchObject({
      region: 'BRUSSELS',
      destination: 'BURIAL_BE',
      revision,
      status: fileStatus(),
      lang: 'FR',
      fallback: false,
      summary: expect.any(Object),
      comparison: null,
    });
    expect(
      view.steps.map((answer) => answer.id),
      'the steps of the file, in its order',
    ).toEqual(stepIds);
  });

  test('serves bxl-inhumation.yaml in French for lang=AR, with fallback, and as DRAFT until it is reviewed', async ({
    request,
  }) => {
    const view = await getJson<ChecklistView>(request, `${CHECKLISTS}/BRUSSELS/BURIAL_BE`, { lang: 'AR' });

    expect(view).toMatchObject({ lang: 'AR', status: fileStatus() });
    expect(fileStatus(), 'the checklist is still a draft (M1-01): served because the e2e stack serves drafts').toBe(
      'DRAFT',
    );
    const languages = textsOf(view).map((text) => text.lang);
    expect(new Set(languages).size > 0 && languages.every((lang) => lang === 'FR' || lang === 'AR')).toBe(true);
    expect(view.fallback, 'fallback says that some text is in French').toBe(languages.includes('FR'));
    expect(view.fallback, 'no Arabic text is reviewed yet (ADR 0008)').toBe(true);
  });

  test('revalidates bxl-inhumation.yaml with its ETag (N4)', async ({ request }) => {
    await expectRevalidation(request, `${CHECKLISTS}/BRUSSELS/BURIAL_BE`, { lang: 'FR' });
  });
});

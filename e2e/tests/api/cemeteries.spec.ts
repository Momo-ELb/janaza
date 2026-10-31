import {
  expectInvalidParameter,
  expectInvalidParameters,
  expectProblem,
  getAllPages,
  getJson,
  type Page,
} from '../../support/api';
import {
  CEMETERIES,
  type CemeteryView,
  expectRevalidation,
  getCemetery,
  repeated,
  searchCemeteries,
} from '../../support/content-api';
import {
  daysAgo,
  E2E_SOURCE,
  localized,
  pointNorthOf,
  reviewed,
  type SeededCemetery,
  withTrailingZero,
} from '../../support/directory';
import { expect, skipNearBrusselsMidnight, test } from '../../support/fixtures';

// GET /api/v1/cemeteries and /api/v1/cemeteries/{key} (M2-13, B1, B5). The cemeteries of a test are in its worker's
// sandbox commune, around its own point (support/directory.ts); the cemeteries of the repository (content/directory/
// cemeteries/) are checked by their presence or absence.

const keys = (cemeteries: { key: string }[]): string[] => cemeteries.map((cemetery) => cemetery.key);

/** Keys in code-point order: the order the API gives for equal names (keys are lower case, digits and dashes). */
const sortedKeys = (cemeteries: SeededCemetery[]): string[] => keys(cemeteries).sort();

const ANDERLECHT = '21001';
const MOLENBEEK = '21012';

test.describe('GET /api/v1/cemeteries (M2-13)', () => {
  test('lists the existing cemeteries by default, the planned ones only when asked (B1)', async ({
    request,
    directory,
  }) => {
    const manager = await directory.organization({ type: 'INTERCOMMUNALE', label: 'Intercommunale Fictive' });
    const existing = await directory.cemetery({ manager, label: 'Cimetière Fictif Existant' });
    const planned = await directory.cemetery({ manager, label: 'Cimetière Fictif Prévu', status: 'PLANNED' });
    const unplaced = await directory.cemetery({
      manager,
      label: 'Cimetière Fictif Prévu Sans Lieu',
      status: 'PLANNED',
      location: null,
      address: null,
    });
    await directory.cemetery({ manager, label: 'Cimetière Fictif Retiré', withdrawn: true });
    const commune = directory.sandbox.communeNis;

    expect(keys(await searchCemeteries(request, { lang: 'FR', commune }))).toEqual([existing.key]);
    expect(keys(await searchCemeteries(request, { lang: 'FR', commune, status: 'PLANNED' }))).toEqual(
      keys([planned, unplaced]),
    );
    expect(
      keys(await searchCemeteries(request, repeated({ lang: 'FR', commune, status: ['EXISTING', 'PLANNED'] }))),
    ).toEqual(keys([existing, planned, unplaced]));
  });

  test('lists the planned cemeteries of the repository only with status=PLANNED', async ({ request, db }) => {
    const { rows } = await db.query<{ key: string; status: string }>(
      `select key, status from cemetery where withdrawn_at is null and key not like 'e2e-%'`,
    );
    const real = (status: string) => rows.filter((row) => row.status === status).map((row) => row.key);
    expect(real('EXISTING').length, 'existing cemeteries in content/directory/cemeteries/').toBeGreaterThan(0);

    const byDefault = keys(await searchCemeteries(request, { lang: 'FR', region: 'BRUSSELS' }));
    const planned = keys(await searchCemeteries(request, { lang: 'FR', region: 'BRUSSELS', status: 'PLANNED' }));

    expect(byDefault).toEqual(expect.arrayContaining(real('EXISTING')));
    for (const key of real('PLANNED')) {
      expect(byDefault, `${key} is planned: not listed by default`).not.toContain(key);
      expect(planned, `${key} is planned: listed with status=PLANNED`).toContain(key);
    }
    for (const key of real('EXISTING')) expect(planned).not.toContain(key);
  });

  test('never hides a cemetery whose condition is UNKNOWN: a filter leaves out only what is known not to fit', async ({
    request,
    directory,
  }) => {
    const manager = await directory.organization({ type: 'INTERCOMMUNALE', label: 'Intercommunale Fictive' });
    const anderlechtOnly = await directory.cemetery({
      manager,
      label: 'Cimetière Fictif Réservé',
      residents: 'RESIDENTS_ONLY',
      residentCommunes: [ANDERLECHT],
      shroud: 'ALLOWED',
    });
    const open = await directory.cemetery({
      manager,
      label: 'Cimetière Fictif Ouvert',
      residents: 'OPEN',
      shroud: 'NOT_ALLOWED',
    });
    const unknown = await directory.cemetery({
      manager,
      label: 'Cimetière Fictif Inconnu',
      residents: 'UNKNOWN',
      shroud: 'UNKNOWN',
    });
    const commune = directory.sandbox.communeNis;

    await test.step('residentOf: only a RESIDENTS_ONLY cemetery of other communes is left out', async () => {
      // By name: Inconnu, Ouvert, Réservé.
      expect(keys(await searchCemeteries(request, { lang: 'FR', commune, residentOf: MOLENBEEK }))).toEqual(
        keys([unknown, open]),
      );
      expect(keys(await searchCemeteries(request, { lang: 'FR', commune, residentOf: ANDERLECHT }))).toEqual(
        keys([unknown, open, anderlechtOnly]),
      );
    });

    await test.step('shroudAllowed=true: only NOT_ALLOWED is left out', async () => {
      expect(keys(await searchCemeteries(request, { lang: 'FR', commune, shroudAllowed: 'true' }))).toEqual(
        keys([unknown, anderlechtOnly]),
      );
    });

    await test.step('both: still the UNKNOWN one', async () => {
      expect(
        keys(await searchCemeteries(request, { lang: 'FR', commune, residentOf: MOLENBEEK, shroudAllowed: 'true' })),
      ).toEqual([unknown.key]);
    });
  });

  test('never hides a cemetery of the repository whose conditions are UNKNOWN', async ({ request, db }) => {
    // UNKNOWN on one condition, and not known to exclude on the other (Vogelenzang, Anderlecht, in M1-04).
    const { rows } = await db.query<{ key: string }>(
      `select key from cemetery
       where withdrawn_at is null and status = 'EXISTING' and key not like 'e2e-%'
         and (residents = 'UNKNOWN' or shroud = 'UNKNOWN') and residents <> 'RESIDENTS_ONLY' and shroud <> 'NOT_ALLOWED'`,
    );
    // eslint-disable-next-line playwright/no-skipped-test -- the content may one day know every condition.
    test.skip(rows.length === 0, 'no cemetery of the repository has an UNKNOWN condition any more');

    const listed = keys(await searchCemeteries(request, { lang: 'FR', residentOf: MOLENBEEK, shroudAllowed: 'true' }));

    expect(listed).toEqual(expect.arrayContaining(keys(rows)));
  });

  test('filters on plot type (OR), commune and region of the commune', async ({ request, directory }) => {
    const manager = await directory.organization({ type: 'INTERCOMMUNALE', label: 'Intercommunale Fictive' });
    const muslim = await directory.cemetery({ manager, label: 'Cimetière Fictif Musulman', plotType: 'MUSLIM' });
    const multifaith = await directory.cemetery({
      manager,
      label: 'Cimetière Fictif Multiconfessionnel',
      plotType: 'MULTIFAITH',
    });
    const commune = directory.sandbox.communeNis;

    expect(keys(await searchCemeteries(request, { lang: 'FR', commune, plotType: 'MUSLIM' }))).toEqual([muslim.key]);
    expect(
      keys(await searchCemeteries(request, repeated({ lang: 'FR', commune, plotType: ['MUSLIM', 'MULTIFAITH'] }))),
    ).toEqual(keys([multifaith, muslim]));
    // The sandbox commune is in Wallonia.
    expect(keys(await searchCemeteries(request, { lang: 'FR', region: 'WALLONIA', limit: 100 }))).toEqual(
      expect.arrayContaining(keys([muslim, multifaith])),
    );
    const brussels = keys(await searchCemeteries(request, { lang: 'FR', region: 'BRUSSELS', limit: 100 }));
    expect(brussels).not.toContain(muslim.key);
    expect(keys(await searchCemeteries(request, { lang: 'FR', commune: '99999' }))).toEqual([]);
  });

  test('searches around a position: by distance, within the radius, never a planned plot without a place (B5)', async ({
    request,
    directory,
  }) => {
    const { center } = directory.sandbox;
    const manager = await directory.organization({ type: 'INTERCOMMUNALE', label: 'Intercommunale Fictive' });
    const at = (km: number, status: 'EXISTING' | 'PLANNED' = 'EXISTING') =>
      directory.cemetery({ manager, label: `Cimetière Fictif à ${km} km`, location: pointNorthOf(center, km), status });
    const five = await at(5);
    const one = await at(1);
    const plannedTwo = await at(2, 'PLANNED');
    const outside = await at(10.1);
    const unplaced = await directory.cemetery({
      manager,
      label: 'Cimetière Fictif Sans Lieu',
      status: 'PLANNED',
      location: null,
    });

    const listed = await searchCemeteries(
      request,
      repeated({ lang: 'FR', lat: center.lat, lon: center.lon, radiusKm: 10, status: ['EXISTING', 'PLANNED'] }),
    );

    expect(keys(listed)).toEqual(keys([one, plannedTwo, five]));
    expect(keys(listed)).not.toContain(outside.key);
    expect(keys(listed)).not.toContain(unplaced.key);
    expect(listed.map((cemetery) => Math.round((cemetery.distanceM ?? 0) / 100))).toEqual([10, 20, 50]);
  });

  test('pages by name and by distance without gap nor duplicate, ties by key', async ({ request, directory }) => {
    const { center } = directory.sandbox;
    const manager = await directory.organization({ type: 'INTERCOMMUNALE', label: 'Intercommunale Fictive' });
    const c = await directory.cemetery({ manager, label: 'Cimetière Fictif C', location: pointNorthOf(center, 3) });
    const a = await directory.cemetery({ manager, label: 'Cimetière Fictif A', location: pointNorthOf(center, 4) });
    const b1 = await directory.cemetery({ manager, label: 'Cimetière Fictif B', location: pointNorthOf(center, 1) });
    const b2 = await directory.cemetery({ manager, label: 'Cimetière Fictif B', location: pointNorthOf(center, 1) });
    const d = await directory.cemetery({ manager, label: 'Cimetière Fictif D', location: pointNorthOf(center, 2) });

    await test.step('by name', async () => {
      const pages = await getAllPages<CemeteryView>(request, CEMETERIES, {
        lang: 'FR',
        commune: directory.sandbox.communeNis,
        limit: 2,
      });

      expect(pages.map((page) => page.data.length)).toEqual([2, 2, 1]);
      expect(pages.flatMap((page) => keys(page.data))).toEqual([a.key, ...sortedKeys([b1, b2]), c.key, d.key]);
    });

    await test.step('by distance', async () => {
      const pages = await getAllPages<CemeteryView>(request, CEMETERIES, {
        lang: 'FR',
        lat: center.lat,
        lon: center.lon,
        limit: 2,
      });

      expect(pages.map((page) => page.data.length)).toEqual([2, 2, 1]);
      expect(pages.flatMap((page) => keys(page.data))).toEqual([...sortedKeys([b1, b2]), d.key, c.key, a.key]);

      // A cursor carries the origin of its search: from another one, its distances would skip or repeat entries.
      const byDistance = pages[0]?.pagination.nextCursor ?? '';
      const params = { lang: 'FR', lat: center.lat, lon: center.lon, limit: 2 };
      for (const origin of [
        { lat: center.lat - 0.001, lon: center.lon },
        { lat: center.lat, lon: center.lon + 0.001 },
      ]) {
        await expectInvalidParameter(
          await request.get(CEMETERIES, { params: { ...params, ...origin, cursor: byDistance } }),
          'cursor',
          'does not match the current search',
        );
      }
      const next = await getJson<Page<CemeteryView>>(request, CEMETERIES, {
        ...params,
        lon: withTrailingZero(center.lon),
        cursor: byDistance,
      });
      expect(keys(next.data), 'the same origin with a trailing zero: the next page').toEqual(
        keys(pages[1]?.data ?? []),
      );
    });
  });

  test('describes a cemetery: manager, named resident communes, conditions, places with their own freshness', async ({
    request,
    directory,
  }) => {
    skipNearBrusselsMidnight();
    const manager = await directory.organization({
      type: 'INTERCOMMUNALE',
      label: 'Intercommunale Fictive',
      nameNl: 'Fictieve Intercommunale',
    });
    const cemetery = await directory.cemetery({
      manager,
      label: 'Cimetière Fictif Complet',
      nameNl: 'Fictieve Begraafplaats',
      plotType: 'MUSLIM',
      residents: 'RESIDENTS_ONLY',
      residentCommunes: [ANDERLECHT, MOLENBEEK],
      concession: 'REQUIRED',
      concessionBodies: 3,
      concessionYears: [30, 50],
      shroud: 'ALLOWED',
      orientation: 'QIBLA',
      places: { available: 120, sources: [E2E_SOURCE], verifiedAt: daysAgo(181) },
      phones: [
        { number: '+3220000006', label: 'CEMETERY', hours: [{ days: ['MO', 'TU'], opens: '08:30', closes: '12:00' }] },
      ],
      note: localized('Une note fictive', { nl: reviewed('Een fictieve notitie') }),
      verifiedAt: daysAgo(180),
    });
    const withoutPlaces = await directory.cemetery({ manager, label: 'Cimetière Fictif Sans Places' });

    const view = await getCemetery(request, cemetery.key, 'NL');

    expect(view).toEqual({
      key: cemetery.key,
      name: cemetery.name,
      nameNl: 'Fictieve Begraafplaats',
      status: 'EXISTING',
      plotType: 'MUSLIM',
      commune: { nisCode: directory.sandbox.communeNis, nameFr: directory.sandbox.communeName, nameNl: null },
      region: 'WALLONIA',
      manager: {
        id: manager.id,
        key: manager.key,
        type: 'INTERCOMMUNALE',
        name: manager.name,
        nameNl: 'Fictieve Intercommunale',
        commune: { nisCode: directory.sandbox.communeNis, nameFr: directory.sandbox.communeName, nameNl: null },
        region: 'WALLONIA',
      },
      address: 'Chemin Fictif 3, 6700 Arlon',
      location: {
        lat: expect.closeTo(directory.sandbox.center.lat, 6),
        lon: expect.closeTo(directory.sandbox.center.lon, 6),
      },
      distanceM: null,
      conditions: {
        residents: {
          rule: 'RESIDENTS_ONLY',
          communes: [
            { nisCode: ANDERLECHT, nameFr: 'Anderlecht', nameNl: 'Anderlecht' },
            { nisCode: MOLENBEEK, nameFr: 'Molenbeek-Saint-Jean', nameNl: 'Sint-Jans-Molenbeek' },
          ],
        },
        concession: { rule: 'REQUIRED', bodies: 3, durationsYears: [30, 50] },
        shroud: 'ALLOWED',
        orientation: 'QIBLA',
      },
      places: {
        available: 120,
        sources: [{ label: E2E_SOURCE.label, url: E2E_SOURCE.url }],
        verifiedAt: daysAgo(181),
        stale: true,
      },
      phones: [
        {
          number: '+3220000006',
          label: 'CEMETERY',
          alwaysOpen: false,
          hours: [{ days: ['MO', 'TU'], opens: '08:30', closes: '12:00' }],
          timeZone: 'Europe/Brussels',
        },
      ],
      email: null,
      website: null,
      note: { text: 'Een fictieve notitie', lang: 'NL' },
      sources: [{ label: E2E_SOURCE.label, url: E2E_SOURCE.url }],
      verifiedAt: daysAgo(180),
      stale: false,
    });

    await test.step('the list gives the same element', async () => {
      const listed = await searchCemeteries(request, { lang: 'NL', commune: directory.sandbox.communeNis });

      expect(listed.find((entry) => entry.key === cemetery.key)).toEqual(view);
      expect(listed.find((entry) => entry.key === withoutPlaces.key)).toMatchObject({
        places: null,
        note: null,
        conditions: { residents: { rule: 'UNKNOWN', communes: [] }, concession: { bodies: null, durationsYears: [] } },
      });
    });

    await test.step('in Arabic, the note is in French', async () => {
      expect((await getCemetery(request, cemetery.key, 'AR')).note).toEqual({ text: 'Une note fictive', lang: 'FR' });
    });
  });

  test('revalidates a search and a detail with their ETag (N4)', async ({ request, directory }) => {
    const cemetery = await directory.cemetery();

    await expectRevalidation(request, CEMETERIES, { lang: 'FR', commune: directory.sandbox.communeNis });
    await expectRevalidation(request, `${CEMETERIES}/${cemetery.key}`, { lang: 'FR' });
  });
});

test.describe('GET /api/v1/cemeteries/{key} (M2-13)', () => {
  test('describes a planned cemetery too, without a place when none is published', async ({ request, directory }) => {
    const planned = await directory.cemetery({
      label: 'Cimetière Fictif Prévu',
      status: 'PLANNED',
      location: null,
      address: null,
    });

    expect(await getCemetery(request, planned.key, 'FR')).toMatchObject({
      key: planned.key,
      status: 'PLANNED',
      location: null,
      address: null,
      distanceM: null,
    });
  });

  test('describes the planned cemeteries of the repository', async ({ request, db }) => {
    const { rows } = await db.query<{ key: string }>(
      `select key from cemetery where withdrawn_at is null and status = 'PLANNED' and key not like 'e2e-%'`,
    );
    for (const { key } of rows) {
      await test.step(key, async () => {
        expect(await getCemetery(request, key, 'FR')).toMatchObject({ key, status: 'PLANNED' });
      });
    }
  });

  test('answers 404 for an unknown and for a withdrawn cemetery', async ({ request, directory }) => {
    const withdrawn = await directory.cemetery({ label: 'Cimetière Fictif Retiré', withdrawn: true });

    for (const key of ['cimetiere-inconnu-fictif', withdrawn.key]) {
      await test.step(key, async () => {
        const response = await request.get(`${CEMETERIES}/${key}`, { params: { lang: 'FR' } });

        await expectProblem(response, { status: 404, type: '/problems/not-found', title: 'Not found' });
        expect(response.headers().etag).toBeUndefined();
      });
    }
  });

  test('refuses a malformed key, and a missing lang', async ({ request }) => {
    for (const key of ['Bad_Key', 'cle--double', 'a'.repeat(61)]) {
      await test.step(key.length > 20 ? 'a key of 61 characters' : key, async () => {
        await expectInvalidParameter(await request.get(`${CEMETERIES}/${key}`, { params: { lang: 'FR' } }), 'key');
      });
    }
    await expectInvalidParameter(await request.get(`${CEMETERIES}/cimetiere-fictif`), 'lang', 'is required');
  });
});

test.describe('GET /api/v1/cemeteries problem details (M2-13, section 5)', () => {
  const invalid: { name: string; params: Record<string, string | number>; parameter: string; message?: string }[] = [
    { name: 'no lang', params: {}, parameter: 'lang', message: 'is required' },
    { name: 'an unknown lang', params: { lang: 'fr' }, parameter: 'lang', message: 'must be one of FR, NL, AR, TR' },
    {
      name: 'an unknown status',
      params: { lang: 'FR', status: 'planned' },
      parameter: 'status',
      message: 'must be one of EXISTING, PLANNED',
    },
    { name: 'an unknown plot type', params: { lang: 'FR', plotType: 'CHRISTIAN' }, parameter: 'plotType' },
    { name: 'an unknown region', params: { lang: 'FR', region: 'XX' }, parameter: 'region' },
    { name: 'a commune that is not a NIS code', params: { lang: 'FR', commune: '2100' }, parameter: 'commune' },
    {
      name: 'a residentOf that is not a NIS code',
      params: { lang: 'FR', residentOf: 'Molenbeek' },
      parameter: 'residentOf',
    },
    {
      name: 'shroudAllowed=false',
      params: { lang: 'FR', shroudAllowed: 'false' },
      parameter: 'shroudAllowed',
      message: 'must be true when present',
    },
    { name: 'a longitude alone', params: { lang: 'FR', lon: 4 }, parameter: 'lat', message: 'lat and lon go together' },
    { name: 'a radius of 0 km', params: { lang: 'FR', lat: 50, lon: 4, radiusKm: 0 }, parameter: 'radiusKm' },
    { name: 'a latitude that is not a number', params: { lang: 'FR', lat: 'north', lon: 4 }, parameter: 'lat' },
    { name: 'a limit above 100', params: { lang: 'FR', limit: 101 }, parameter: 'limit' },
    { name: 'a tampered cursor', params: { lang: 'FR', cursor: 'bm90LWEtY3Vyc29y' }, parameter: 'cursor' },
  ];

  for (const { name, params, parameter, message } of invalid) {
    test(`rejects ${name} with invalid-parameter on ${parameter}`, async ({ request }) => {
      await expectInvalidParameter(await request.get(CEMETERIES, { params }), parameter, message);
    });
  }

  test('reports independent invalid parameters together', async ({ request }) => {
    await expectInvalidParameters(
      await request.get(CEMETERIES, { params: { lang: 'FR', status: 'X', residentOf: '1', shroudAllowed: 'no' } }),
      ['status', 'residentOf', 'shroudAllowed'],
    );
  });
});

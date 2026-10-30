import { randomUUID } from 'node:crypto';

import {
  expectInvalidParameter,
  expectInvalidParameters,
  expectProblem,
  getAllPages,
  getJson,
  type Page,
} from '../../support/api';
import {
  expectRevalidatable,
  expectRevalidation,
  getOrganization,
  ORGANIZATIONS,
  type OrganizationView,
  repeated,
  searchOrganizations,
} from '../../support/content-api';
import {
  daysAgo,
  E2E_SOURCE,
  localized,
  pointNorthOf,
  reviewed,
  type SeededOrganization,
  toReview,
  withTrailingZero,
} from '../../support/directory';
import { expect, skipNearBrusselsMidnight, test } from '../../support/fixtures';
import { todayInBrussels } from '../../support/time';

// GET /api/v1/organizations and /api/v1/organizations/{id} (M2-13, B2 to B4, A5). The organizations of a test are in
// its worker's sandbox (support/directory.ts): a Wallonia commune of its own, around a point of its own, so that the
// searches on that commune or around that point only find them.

const ids = (organizations: { id: string }[]): string[] => organizations.map((organization) => organization.id);

/** The ids in the order the API must give for equal names: by id (UUID order is the order of its hex text). */
const byId = (organizations: SeededOrganization[]): string[] => ids(organizations).sort();

test.describe('GET /api/v1/organizations (M2-13)', () => {
  test('lists the active organizations by name then id, never a withdrawn one', async ({ request, directory }) => {
    const twins = [
      await directory.organization({ label: 'Mosquée Fictive Jumelle' }),
      await directory.organization({ label: 'Mosquée Fictive Jumelle' }),
    ];
    const first = await directory.organization({ label: 'Association Fictive' });
    const last = await directory.organization({ type: 'FUNERAL_HOME', label: 'Pompes Funèbres Fictives' });
    await directory.organization({ label: 'Mosquée Fictive Retirée', withdrawn: true });

    const listed = await searchOrganizations(request, { lang: 'FR', commune: directory.sandbox.communeNis });

    expect(ids(listed)).toEqual([first.id, ...byId(twins), last.id]);
    for (const organization of listed) expect(organization.distanceM).toBeNull();
  });

  test('lists every active organization when there is no filter, the content of the repository included', async ({
    request,
    directory,
    db,
  }) => {
    const mine = await directory.organization({ label: 'Mosquée Fictive Sans Filtre' });
    const withdrawn = await directory.organization({ label: 'Mosquée Fictive Retirée', withdrawn: true });

    const listed = await searchOrganizations(request, { lang: 'FR', limit: 100 });

    const listedIds = ids(listed);
    expect(new Set(listedIds).size, 'no organization twice').toBe(listedIds.length);
    expect(listedIds).toContain(mine.id);
    expect(listedIds).not.toContain(withdrawn.id);
    // The order of the database's collation: the same rows read in SQL, those of other workers left out.
    const { rows } = await db.query<{ id: string }>(
      `select id from organization where withdrawn_at is null and (name not like 'E2E %' or id = $1) order by name, id`,
      [mine.id],
    );
    const stable = new Set(rows.map((row) => row.id));
    expect(listedIds.filter((id) => stable.has(id))).toEqual(rows.map((row) => row.id));
  });

  test('filters on types (OR), commune, region served, country of repatriation and on call (B3, B4, A5)', async ({
    request,
    directory,
  }) => {
    const mosque = await directory.organization({
      label: 'Mosquée Fictive',
      washingRoom: true,
      languages: ['ar', 'fr'],
    });
    const funeralHome = await directory.organization({
      type: 'FUNERAL_HOME',
      label: 'Pompes Funèbres Fictives de Garde',
      onCall: true,
      services: ['WASHING', 'TRANSPORT', 'REPATRIATION'],
      repatriationCountries: ['MA'],
      phones: [{ number: '+3220000002', label: 'EMERGENCY', always_open: true }],
    });
    const consulateMa = await directory.organization({ type: 'CONSULATE', label: 'Consulat Fictif MA', country: 'MA' });
    const consulateTr = await directory.organization({ type: 'CONSULATE', label: 'Consulat Fictif TR', country: 'TR' });
    // Outside the sandbox commune: Flanders, one of them serving Brussels (B3, zones covered).
    const flemishServingBrussels = await directory.organization({
      type: 'FUNERAL_HOME',
      label: 'Pompes Funèbres Fictives de Flandre',
      commune: null,
      region: 'FLANDERS',
      serviceRegions: ['BRUSSELS', 'FLANDERS'],
    });
    const flemishMosque = await directory.organization({
      label: 'Mosquée Fictive de Flandre',
      commune: null,
      region: 'FLANDERS',
    });
    const commune = directory.sandbox.communeNis;

    await test.step('type, repeated: one of the types', async () => {
      const listed = await searchOrganizations(
        request,
        repeated({ lang: 'FR', commune, type: ['MOSQUE', 'CONSULATE'] }),
      );

      expect(ids(listed).sort()).toEqual(ids([mosque, consulateMa, consulateTr]).sort());
    });

    await test.step('commune: only the organizations of the commune', async () => {
      const listed = await searchOrganizations(request, { lang: 'FR', commune });

      expect(ids(listed).sort()).toEqual(ids([mosque, funeralHome, consulateMa, consulateTr]).sort());
    });

    await test.step('a well-formed commune that does not exist: nothing', async () => {
      expect(await searchOrganizations(request, { lang: 'FR', commune: '99999' })).toEqual([]);
    });

    await test.step('region: located in it, or a funeral home that serves it', async () => {
      const listed = ids(await searchOrganizations(request, { lang: 'FR', region: 'BRUSSELS', limit: 100 }));

      expect(listed).toContain(flemishServingBrussels.id);
      expect(listed).not.toContain(flemishMosque.id);
      expect(listed).not.toContain(mosque.id);
    });

    await test.step('country: its consulate, or a funeral home that repatriates there', async () => {
      const listed = await searchOrganizations(request, { lang: 'FR', commune, country: 'MA' });

      expect(ids(listed).sort()).toEqual(ids([funeralHome, consulateMa]).sort());
    });

    await test.step('onCall=true: reachable 24/7', async () => {
      const listed = await searchOrganizations(request, { lang: 'FR', commune, onCall: 'true' });

      expect(ids(listed)).toEqual([funeralHome.id]);
    });

    await test.step('filters combine (AND)', async () => {
      const listed = await searchOrganizations(
        request,
        repeated({ lang: 'FR', commune, type: ['FUNERAL_HOME', 'CONSULATE'], country: 'TR' }),
      );

      expect(ids(listed)).toEqual([consulateTr.id]);
    });
  });

  test('searches around a position: by distance, within the radius only (B5)', async ({ request, directory }) => {
    const { center } = directory.sandbox;
    const at = (km: number) =>
      directory.organization({ label: `Mosquée Fictive à ${km} km`, location: pointNorthOf(center, km) });
    const nine = await at(9.9);
    const one = await at(1);
    const three = await at(3);
    const outside = await at(10.1);

    const listed = await searchOrganizations(request, { lang: 'FR', lat: center.lat, lon: center.lon, radiusKm: 10 });

    expect(ids(listed)).toEqual(ids([one, three, nine]));
    expect(ids(listed)).not.toContain(outside.id);
    const distances = listed.map((organization) => organization.distanceM ?? Number.NaN);
    expect(distances[0]).toBeCloseTo(1_000, -1);
    expect(distances[1]).toBeCloseTo(3_000, -1);
    expect(distances[2]).toBeCloseTo(9_900, -1);

    await test.step('10 km by default', async () => {
      expect(ids(await searchOrganizations(request, { lang: 'FR', lat: center.lat, lon: center.lon }))).toEqual(
        ids([one, three, nine]),
      );
    });
  });

  test('pages by name without gap nor duplicate, equal names by id', async ({ request, directory }) => {
    const c = await directory.organization({ label: 'Mosquée Fictive C' });
    const a = await directory.organization({ label: 'Mosquée Fictive A' });
    const b1 = await directory.organization({ label: 'Mosquée Fictive B' });
    const b2 = await directory.organization({ label: 'Mosquée Fictive B' });
    const d = await directory.organization({ label: 'Mosquée Fictive D' });

    const pages = await getAllPages<OrganizationView>(request, ORGANIZATIONS, {
      lang: 'FR',
      commune: directory.sandbox.communeNis,
      limit: 2,
    });

    expect(pages.map((page) => page.data.length)).toEqual([2, 2, 1]);
    expect(pages.flatMap((page) => ids(page.data))).toEqual([a.id, ...byId([b1, b2]), c.id, d.id]);
  });

  test('pages by distance without gap nor duplicate, equal distances by id', async ({ request, directory }) => {
    const { center } = directory.sandbox;
    const near = await directory.organization({ label: 'Mosquée Fictive Proche', location: pointNorthOf(center, 0.5) });
    const twins = [
      await directory.organization({ label: 'Mosquée Fictive Jumelle', location: pointNorthOf(center, 2) }),
      await directory.organization({ label: 'Mosquée Fictive Jumelle', location: pointNorthOf(center, 2) }),
    ];
    const far = await directory.organization({ label: 'Mosquée Fictive Loin', location: pointNorthOf(center, 4) });
    const farther = await directory.organization({
      label: 'Mosquée Fictive Plus Loin',
      location: pointNorthOf(center, 6),
    });
    const params = { lang: 'FR', lat: center.lat, lon: center.lon, limit: 2 };

    const pages = await getAllPages<OrganizationView>(request, ORGANIZATIONS, params);

    expect(pages.map((page) => page.data.length)).toEqual([2, 2, 1]);
    expect(pages.flatMap((page) => ids(page.data))).toEqual([near.id, ...byId(twins), far.id, farther.id]);

    await test.step('a cursor of a search by distance is refused in a search by name, and the reverse', async () => {
      const byDistance = pages[0]?.pagination.nextCursor ?? '';
      const byName = (
        await getJson<{ pagination: { nextCursor: string } }>(request, ORGANIZATIONS, {
          lang: 'FR',
          commune: directory.sandbox.communeNis,
          limit: 1,
        })
      ).pagination.nextCursor;

      await expectInvalidParameter(
        await request.get(ORGANIZATIONS, { params: { lang: 'FR', cursor: byDistance } }),
        'cursor',
        'does not match the current search',
      );
      await expectInvalidParameter(
        await request.get(ORGANIZATIONS, { params: { ...params, cursor: byName } }),
        'cursor',
        'does not match the current search',
      );
    });

    await test.step('a cursor of a search by distance is refused from another origin, taken from the same one', async () => {
      const byDistance = pages[0]?.pagination.nextCursor ?? '';

      // From another origin, the distances of the cursor would skip or repeat entries (review of sprint 2).
      for (const origin of [
        { lat: center.lat + 0.001, lon: center.lon },
        { lat: center.lat, lon: center.lon - 0.001 },
      ]) {
        await expectInvalidParameter(
          await request.get(ORGANIZATIONS, { params: { ...params, ...origin, cursor: byDistance } }),
          'cursor',
          'does not match the current search',
        );
      }
      // The same origin, written with a trailing zero: the same number, the next page.
      const next = await getJson<Page<OrganizationView>>(request, ORGANIZATIONS, {
        ...params,
        lat: withTrailingZero(center.lat),
        cursor: byDistance,
      });
      expect(ids(next.data)).toEqual(ids(pages[1]?.data ?? []));
    });
  });

  test('describes an organization in camelCase: key, phones, verifiedAt and stale, never verifiedBy (B2, N10)', async ({
    request,
    directory,
  }) => {
    skipNearBrusselsMidnight();
    const mosque = await directory.organization({
      label: 'Mosquée Fictive Complète',
      nameNl: 'Fictieve Moskee',
      languages: ['ar', 'fr', 'nl'],
      washingRoom: true,
      email: 'contact@example.org',
      website: 'https://www.example.org/mosquee-fictive',
      phones: [
        { number: '+3220000003', label: 'JANAZA', hours: [{ days: ['MO', 'FR'], opens: '09:00', closes: '24:00' }] },
        { number: '+212500000004', label: 'CALL_CENTER', time_zone: 'Africa/Casablanca' },
        { number: '+3220000005', label: 'EMERGENCY', always_open: true },
      ],
      onCall: true,
      verifiedAt: daysAgo(180),
    });
    const old = await directory.organization({ label: 'Mosquée Fictive Ancienne', verifiedAt: daysAgo(181) });

    const listed = await searchOrganizations(request, { lang: 'NL', commune: directory.sandbox.communeNis });
    const view = listed.find((organization) => organization.id === mosque.id);

    expect(view).toEqual({
      id: mosque.id,
      key: null,
      type: 'MOSQUE',
      name: mosque.name,
      nameNl: 'Fictieve Moskee',
      address: 'Rue Fictive 1, 6700 Arlon',
      commune: { nisCode: directory.sandbox.communeNis, nameFr: directory.sandbox.communeName, nameNl: null },
      region: 'WALLONIA',
      location: {
        lat: expect.closeTo(directory.sandbox.center.lat, 6),
        lon: expect.closeTo(directory.sandbox.center.lon, 6),
      },
      distanceM: null,
      languages: ['ar', 'fr', 'nl'],
      phones: [
        {
          number: '+3220000003',
          label: 'JANAZA',
          alwaysOpen: false,
          hours: [{ days: ['MO', 'FR'], opens: '09:00', closes: '24:00' }],
          timeZone: 'Europe/Brussels',
        },
        {
          number: '+212500000004',
          label: 'CALL_CENTER',
          alwaysOpen: false,
          hours: null,
          timeZone: 'Africa/Casablanca',
        },
        { number: '+3220000005', label: 'EMERGENCY', alwaysOpen: true, hours: null, timeZone: 'Europe/Brussels' },
      ],
      email: 'contact@example.org',
      website: 'https://www.example.org/mosquee-fictive',
      onCall: true,
      washingRoom: true,
      services: [],
      repatriationCountries: [],
      serviceRegions: [],
      country: null,
      jurisdiction: null,
      documents: null,
      note: null,
      sources: [],
      verifiedAt: daysAgo(180),
      stale: false,
    });
    expect(listed.find((organization) => organization.id === old.id)).toMatchObject({
      verifiedAt: daysAgo(181),
      stale: true,
    });

    await test.step('the detail is the same element', async () => {
      expect(await getOrganization(request, mosque.id, 'NL')).toEqual(view);
    });
  });

  test('serves the texts of a consulate in the language asked once reviewed, else in French (B4, S3)', async ({
    request,
    directory,
  }) => {
    const today = todayInBrussels();
    const consulate = await directory.organization({
      type: 'CONSULATE',
      label: 'Consulat Fictif',
      country: 'TR',
      details: {
        note: localized('Une note fictive', { nl: reviewed('Een fictieve notitie') }),
        jurisdiction: {
          text: localized('Une compétence fictive', { nl: toReview('Een fictieve bevoegdheid') }),
          sources: [E2E_SOURCE],
          verified_at: today,
          to_verify: { ask: { kind: 'CONSULATE' } },
        },
        documents: {
          items: [
            {
              role: 'BRING',
              text: localized('Un laissez-passer fictif', { nl: reviewed('Een fictieve laissez-passer') }),
            },
          ],
          sources: [E2E_SOURCE],
          verified_at: daysAgo(200),
        },
      },
    });

    const view = await getOrganization(request, consulate.id, 'NL');

    expect(view).toMatchObject({
      key: consulate.key,
      type: 'CONSULATE',
      country: 'TR',
      note: { text: 'Een fictieve notitie', lang: 'NL' },
      jurisdiction: {
        text: { text: 'Une compétence fictive', lang: 'FR' },
        sources: [{ label: E2E_SOURCE.label, url: E2E_SOURCE.url }],
        verifiedAt: today,
        stale: false,
        toVerify: { ask: { kind: 'CONSULATE', organizationId: null, cemeteryKey: null } },
      },
      documents: {
        items: [{ role: 'BRING', text: { text: 'Een fictieve laissez-passer', lang: 'NL' } }],
        verifiedAt: daysAgo(200),
        stale: true,
      },
      sources: [{ label: E2E_SOURCE.label, url: E2E_SOURCE.url }],
    });
    expect(await getOrganization(request, consulate.id, 'AR')).toMatchObject({
      note: { text: 'Une note fictive', lang: 'FR' },
      documents: { items: [{ text: { text: 'Un laissez-passer fictif', lang: 'FR' } }] },
    });
  });

  test('revalidates a search and a detail with their ETag, and changes it when an entry changes (N4)', async ({
    request,
    directory,
  }) => {
    const mosque = await directory.organization({ label: 'Mosquée Fictive Cache' });
    const params = { lang: 'FR', commune: directory.sandbox.communeNis };

    const before = await expectRevalidation(request, ORGANIZATIONS, params);
    await expectRevalidation(request, `${ORGANIZATIONS}/${mosque.id}`, { lang: 'FR' });

    await directory.organization({ label: 'Mosquée Fictive Nouvelle' });
    const response = await request.get(ORGANIZATIONS, { params, headers: { 'if-none-match': before } });

    expect(response.status(), 'a new entry: the kept copy is no longer current').toBe(200);
    expect(expectRevalidatable(response)).not.toBe(before);
  });
});

test.describe('GET /api/v1/organizations/{id} (M2-13)', () => {
  test('answers 404 for an unknown and for a withdrawn organization', async ({ request, directory }) => {
    const withdrawn = await directory.organization({ label: 'Mosquée Fictive Retirée', withdrawn: true });

    for (const id of [randomUUID(), withdrawn.id]) {
      await test.step(id, async () => {
        const response = await request.get(`${ORGANIZATIONS}/${id}`, { params: { lang: 'FR' } });

        await expectProblem(response, { status: 404, type: '/problems/not-found', title: 'Not found' });
        expect(response.headers().etag).toBeUndefined();
      });
    }
  });

  test('refuses an id that is not a UUID, and a missing lang', async ({ request }) => {
    await expectInvalidParameter(await request.get(`${ORGANIZATIONS}/mosquee-42`, { params: { lang: 'FR' } }), 'id');
    await expectInvalidParameter(await request.get(`${ORGANIZATIONS}/${randomUUID()}`), 'lang', 'is required');
  });
});

test.describe('GET /api/v1/organizations problem details (M2-13, section 5)', () => {
  const invalid: { name: string; params: Record<string, string | number>; parameter: string; message?: string }[] = [
    { name: 'no lang', params: {}, parameter: 'lang', message: 'is required' },
    { name: 'an unknown lang', params: { lang: 'EN' }, parameter: 'lang', message: 'must be one of FR, NL, AR, TR' },
    { name: 'an unknown type', params: { lang: 'FR', type: 'CHURCH' }, parameter: 'type' },
    { name: 'an unknown region', params: { lang: 'FR', region: 'brussels' }, parameter: 'region' },
    { name: 'a commune that is not a NIS code', params: { lang: 'FR', commune: 'Arlon' }, parameter: 'commune' },
    { name: 'a country in lower case', params: { lang: 'FR', country: 'ma' }, parameter: 'country' },
    {
      name: 'onCall=false',
      params: { lang: 'FR', onCall: 'false' },
      parameter: 'onCall',
      message: 'must be true when present',
    },
    {
      name: 'onCall=yes',
      params: { lang: 'FR', onCall: 'yes' },
      parameter: 'onCall',
      message: 'must be true when present',
    },
    {
      name: 'a radius without a point',
      params: { lang: 'FR', radiusKm: 5 },
      parameter: 'radiusKm',
      message: 'requires lat and lon',
    },
    { name: 'a latitude alone', params: { lang: 'FR', lat: 50 }, parameter: 'lon', message: 'lat and lon go together' },
    { name: 'a latitude above 90', params: { lang: 'FR', lat: 90.5, lon: 5 }, parameter: 'lat' },
    { name: 'a radius above 50 km', params: { lang: 'FR', lat: 50, lon: 5, radiusKm: 50.5 }, parameter: 'radiusKm' },
    {
      name: 'a radius that is not a number',
      params: { lang: 'FR', lat: 50, lon: 5, radiusKm: 'NaN' },
      parameter: 'radiusKm',
    },
    { name: 'a limit of 0', params: { lang: 'FR', limit: 0 }, parameter: 'limit' },
    { name: 'a limit above 100', params: { lang: 'FR', limit: 101 }, parameter: 'limit' },
    { name: 'a tampered cursor', params: { lang: 'FR', cursor: 'tampered' }, parameter: 'cursor' },
  ];

  for (const { name, params, parameter, message } of invalid) {
    test(`rejects ${name} with invalid-parameter on ${parameter}`, async ({ request }) => {
      await expectInvalidParameter(await request.get(ORGANIZATIONS, { params }), parameter, message);
    });
  }

  test('reports independent invalid parameters together', async ({ request }) => {
    await expectInvalidParameters(
      await request.get(ORGANIZATIONS, { params: { lang: 'XX', commune: '123', onCall: 'false', limit: 0 } }),
      ['lang', 'commune', 'onCall', 'limit'],
    );
  });

  test('accepts the bounds of each range', async ({ request, directory }) => {
    const { center } = directory.sandbox;
    for (const params of [
      { lang: 'FR', ...center, radiusKm: 50, limit: 100 },
      { lang: 'FR', ...center, radiusKm: 0.1, limit: 1 },
      { lang: 'FR', lat: -90, lon: -180 },
      { lang: 'FR', lat: 90, lon: 180 },
    ]) {
      await test.step(JSON.stringify(params), async () => {
        const response = await request.get(ORGANIZATIONS, { params });

        expect(response.status(), await response.text()).toBe(200);
      });
    }
  });
});

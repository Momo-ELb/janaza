import { expectInvalidParameter, getJson } from '../../support/api';
import { type Commune, COMMUNES, expectRevalidation } from '../../support/content-api';
import { expect, test } from '../../support/fixtures';

// GET /api/v1/communes (M2-13, section 4; B5, A5): a short reference list, not paginated, sorted by French name.

/** The 19 communes of the Brussels-Capital Region (Statbel REFNIS, migration V2). */
const BRUSSELS_NIS_CODES = Array.from({ length: 19 }, (_, index) => String(21001 + index));

test.describe('GET /api/v1/communes (M2-13)', () => {
  test('lists the 19 communes of Brussels by French name, with their Dutch name', async ({ request, db }) => {
    const { data } = await getJson<{ data: Commune[] }>(request, COMMUNES, { region: 'BRUSSELS' });

    expect(data.map((commune) => commune.nisCode).sort()).toEqual(BRUSSELS_NIS_CODES);
    // Sorted in the collation of the database: the same list read in SQL.
    const { rows } = await db.query<Commune>(
      `select nis_code as "nisCode", name_fr as "nameFr", name_nl as "nameNl", region
       from commune where region = 'BRUSSELS' order by name_fr, nis_code`,
    );
    expect(data).toEqual(rows);
    expect(data.find((commune) => commune.nisCode === '21007')).toEqual({
      nisCode: '21007',
      nameFr: 'Forest',
      nameNl: 'Vorst',
      region: 'BRUSSELS',
    });
  });

  test('lists in Flanders the 2 communes that host a Brussels cemetery (V8)', async ({ request }) => {
    expect(await getJson<{ data: Commune[] }>(request, COMMUNES, { region: 'FLANDERS' })).toEqual({
      data: [
        { nisCode: '23003', nameFr: 'Beersel', nameNl: 'Beersel', region: 'FLANDERS' },
        { nisCode: '23103', nameFr: 'Wezembeek-Oppem', nameNl: 'Wezembeek-Oppem', region: 'FLANDERS' },
      ],
    });
  });

  test('lists every commune without a region, unpaginated', async ({ request }) => {
    const body = await getJson<{ data: Commune[]; pagination?: unknown }>(request, COMMUNES);

    expect(body.pagination, 'a short reference list: no pagination').toBeUndefined();
    expect(body.data.map((commune) => commune.nisCode)).toEqual(expect.arrayContaining(BRUSSELS_NIS_CODES));
  });

  test('refuses an unknown region with invalid-parameter', async ({ request }) => {
    await expectInvalidParameter(
      await request.get(COMMUNES, { params: { region: 'brussels' } }),
      'region',
      'must be one of BRUSSELS, FLANDERS, WALLONIA',
    );
  });

  test('revalidates the list with its ETag (N4)', async ({ request }) => {
    await expectRevalidation(request, COMMUNES, { region: 'BRUSSELS' });
  });
});

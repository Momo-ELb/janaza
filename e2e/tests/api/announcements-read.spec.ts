import { randomUUID } from 'node:crypto';

import type { APIRequestContext } from '@playwright/test';

import {
  ADMIN_ANNOUNCEMENTS,
  ADMIN_REPORTS,
  CONSENT,
  expectNoTrace,
  expectPageGone,
  FEED,
  type FeedItem,
  type FeedSearch,
  feedSearches,
  idsOf,
  insertAnnouncement,
  internalPage,
  NO_STORE_CACHE_CONTROL,
  PAGE_NOT_FOUND,
  pageNotFound,
  pageView,
  PRAYER_ORDER,
  PUBLISHER_NOTIFICATIONS,
  randomShortId,
  readFeed,
} from '../../support/announcements';
import { expectInvalidParameter, expectInvalidParameters, getAllPages, type Page } from '../../support/api';
import { bearer } from '../../support/auth';
import { expect, skipNearBrusselsMidnight, test } from '../../support/fixtures';
import {
  announcementBody,
  brusselsMidnight,
  fictitiousName,
  PUBLISHER_ANNOUNCEMENTS,
  type PublishedAnnouncement,
  type PublisherAnnouncementView,
  type SignedIn,
} from '../../support/publishers';
import { addDays, todayInBrussels } from '../../support/time';

// The read side of the announcements (M2-21 spec, sections 3 to 5 and 9; C3, C5, N5, P1, P6; ADR 0004, point 11; ADR
// 0005, points 2 to 4), against the real stack: the public feed, the internal page that the public pages read with the
// internal token, and the private log of a publisher. Each test publishes in its worker's sandbox, whose commune and
// center only hold its own organizations (support/directory.ts).

/** The address of every organization of the tests' directory (support/directory.ts). */
const E2E_ADDRESS = 'Rue Fictive 1, 6700 Arlon';

/** "yyyy-mm-dd PRAYER" of each item: the order of the feed. */
function slots(items: { prayerDate: string; prayer: string }[]): string[] {
  return items.map(({ prayerDate, prayer }) => `${prayerDate} ${prayer}`);
}

/** True when the items are sorted by date, then by the order of the prayers of a day. */
function sortedByDateAndPrayer(items: FeedItem[]): boolean {
  return items.every((item, index) => {
    const previous = items[index - 1];
    if (previous === undefined) return true;
    if (previous.prayerDate !== item.prayerDate) return previous.prayerDate < item.prayerDate;
    return PRAYER_ORDER.indexOf(previous.prayer) <= PRAYER_ORDER.indexOf(item.prayer);
  });
}

async function privateLog(
  request: APIRequestContext,
  publisher: SignedIn,
  params: Record<string, string> = {},
): Promise<{ text: string; data: PublisherAnnouncementView[] }> {
  const pages = await getAllPages<PublisherAnnouncementView>(
    request,
    PUBLISHER_ANNOUNCEMENTS,
    { ...params, limit: 100 },
    { headers: publisher.headers },
  );
  return { text: JSON.stringify(pages), data: pages.flatMap((page) => page.data) };
}

/** The cursor with one character changed in its middle. */
function tampered(cursor: string): string {
  const middle = Math.floor(cursor.length / 2);
  return `${cursor.slice(0, middle)}${cursor[middle] === 'A' ? 'B' : 'A'}${cursor.slice(middle + 1)}`;
}

test.describe('GET /api/v1/announcements, the public feed (M2-21, section 3; C3, N5, P1)', () => {
  test('C3 N5 P1 lists by commune, position and organization, never a name, a short id or a UUID, in its pages or decoded cursors', async ({
    request,
    portal,
    directory,
  }) => {
    const { sandbox } = directory;
    const mosque = await portal.mosque();
    const funeralHome = await portal.funeralHome();
    const mosquePublisher = await portal.seedPublisher(mosque, { trusted: true });
    const funeralPublisher = await portal.seedPublisher(
      { id: funeralHome.id, type: 'FUNERAL_HOME' },
      { trusted: true },
    );
    const tomorrow = addDays(todayInBrussels(), 1);
    const dayAfter = addDays(tomorrow, 1);
    const names = [fictitiousName(), fictitiousName()];
    const published: PublishedAnnouncement[] = [
      await portal.publish(
        mosquePublisher,
        announcementBody(mosque.id, { ...CONSENT, deceasedName: names[0], prayerDate: tomorrow, prayer: 'ASR' }),
      ),
      await portal.publish(
        mosquePublisher,
        announcementBody(mosque.id, { prayerDate: tomorrow, gender: 'FEMALE', estimatedTime: '13:30' }),
      ),
      await portal.publish(
        funeralPublisher,
        announcementBody(
          mosque.id,
          { ...CONSENT, deceasedName: names[1], prayerDate: dayAfter, prayer: 'FAJR' },
          funeralHome.id,
        ),
      ),
    ];
    const forbidden = {
      texts: [
        ...names,
        ...published.map((one) => one.announcement.shortId),
        mosquePublisher.id,
        funeralPublisher.id,
        'Fictif',
      ],
      uuids: published.map((one) => one.announcement.id),
    };
    const expectedSlots = [`${tomorrow} DHUHR`, `${tomorrow} ASR`, `${dayAfter} FAJR`];

    for (const search of feedSearches(sandbox, mosque.id)) {
      await test.step(`search ${Object.keys(search).join(', ')}, one item a page`, async () => {
        const trace = await readFeed(request, search);

        expect(slots(trace.items)).toEqual(expectedSlots);
        expect(trace.cursors).toHaveLength(2);
        expectNoTrace(trace, forbidden);
        const byPosition = 'lat' in search;
        for (const item of trace.items) {
          expect(item.mosque).toEqual({
            id: mosque.id,
            name: mosque.name,
            address: E2E_ADDRESS,
            commune: { nisCode: sandbox.communeNis, nameFr: sandbox.communeName, nameNl: null },
            location: { lat: expect.closeTo(sandbox.center.lat, 5), lon: expect.closeTo(sandbox.center.lon, 5) },
          });
          expect(item.distanceM === null, 'distanceM in a search by position only').toBe(!byPosition);
        }
      });
    }

    await test.step('the items: the formula of gender, the prayer and its estimated time, the end of the announcement', async () => {
      const { items } = await readFeed(request, { commune: sandbox.communeNis }, { limit: 10 });
      expect(items.map(({ gender, estimatedTime, expiresAt }) => ({ gender, estimatedTime, expiresAt }))).toEqual([
        { gender: 'FEMALE', estimatedTime: '13:30', expiresAt: brusselsMidnight(addDays(tomorrow, 7)) },
        { gender: 'MALE', estimatedTime: null, expiresAt: brusselsMidnight(addDays(tomorrow, 7)) },
        { gender: 'MALE', estimatedTime: null, expiresAt: brusselsMidnight(addDays(dayAfter, 7)) },
      ]);
    });

    await test.step('by the publishing organization: the funeral home finds the prayer it published', async () => {
      const trace = await readFeed(request, { organizationId: funeralHome.id });
      expect(slots(trace.items)).toEqual([`${dayAfter} FAJR`]);
      expectNoTrace(trace, forbidden);
    });

    await test.step('a token, even a broken one, is ignored: the feed is public', async () => {
      const response = await request.get(FEED, {
        params: { commune: sandbox.communeNis },
        headers: bearer('not-a-jwt'),
      });
      expect(response.status(), await response.text()).toBe(200);
      expect(slots(((await response.json()) as Page<FeedItem>).data)).toEqual(expectedSlots);
    });
  });

  test('C3 C5 lists the prayers of today and later only, published and live, sorted, on every page', async ({
    request,
    portal,
    directory,
    db,
  }) => {
    skipNearBrusselsMidnight();
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const today = todayInBrussels();
    const tomorrow = addDays(today, 1);
    await portal.publish(publisher, announcementBody(mosque.id, { prayerDate: tomorrow, prayer: 'ISHA' }));
    await portal.publish(publisher, announcementBody(mosque.id, { prayerDate: today, prayer: 'MAGHRIB' }));
    const withdrawn = idsOf(
      await portal.publish(publisher, announcementBody(mosque.id, { prayerDate: today, prayer: 'FAJR' })),
    );
    const withdrawal = await request.post(`${PUBLISHER_ANNOUNCEMENTS}/${withdrawn.id}/withdrawal`, {
      headers: publisher.headers,
    });
    expect(withdrawal.status(), await withdrawal.text()).toBe(200);
    const yesterday = await insertAnnouncement(db, mosque.id, 'PUBLISHED_YESTERDAY');
    const draft = await insertAnnouncement(db, mosque.id, 'DRAFT');
    const expired = await insertAnnouncement(db, mosque.id, 'EXPIRED');

    const trace = await readFeed(request, { commune: directory.sandbox.communeNis });

    expect(slots(trace.items)).toEqual([`${today} MAGHRIB`, `${tomorrow} ISHA`]);
    expect(sortedByDateAndPrayer(trace.items)).toBe(true);
    for (const item of trace.items) expect(item.prayerDate >= today, 'today or later on every page').toBe(true);
    expectNoTrace(trace, {
      texts: [withdrawn.shortId, yesterday.shortId, draft.shortId, expired.shortId],
      uuids: [withdrawn.id, yesterday.id, draft.id, expired.id],
    });

    await test.step('a prayer of yesterday is still on its page until its end (C5), though no longer in the feed', async () => {
      expect((await pageView(request, yesterday.shortId)).prayerDate).toBe(addDays(today, -1));
    });
  });

  test('C3 P1 refuses a tampered cursor, a cursor of another search, and a search without exactly one place', async ({
    request,
    portal,
    directory,
  }) => {
    const { sandbox } = directory;
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const tomorrow = addDays(todayInBrussels(), 1);
    for (const prayer of ['DHUHR', 'ASR']) {
      await portal.publish(publisher, announcementBody(mosque.id, { prayerDate: tomorrow, prayer }));
    }
    const search = { commune: sandbox.communeNis, limit: 1 };
    const first = (await (await request.get(FEED, { params: search })).json()) as Page<FeedItem>;
    const cursor = first.pagination.nextCursor ?? '';
    expect(cursor).not.toBe('');

    await test.step('the cursor of the same search gives the next page', async () => {
      const next = await request.get(FEED, { params: { ...search, cursor } });
      expect(next.status(), await next.text()).toBe(200);
      expect(slots(((await next.json()) as Page<FeedItem>).data)).toEqual([`${tomorrow} ASR`]);
    });

    await test.step('a cursor changed by one character, or cut, is unknown or corrupted', async () => {
      for (const changed of [tampered(cursor), cursor.slice(0, -4), `${cursor}AAAA`]) {
        await expectInvalidParameter(
          await request.get(FEED, { params: { ...search, cursor: changed } }),
          'cursor',
          'unknown or corrupted cursor',
        );
      }
    });

    await test.step('a cursor reused in another search does not match it', async () => {
      for (const other of [
        { organizationId: mosque.id },
        { lat: sandbox.center.lat, lon: sandbox.center.lon },
        { commune: '00999' },
      ] as FeedSearch[]) {
        await expectInvalidParameter(
          await request.get(FEED, { params: { ...other, cursor } }),
          'cursor',
          'does not match the current search',
        );
      }
    });

    await test.step('no criterion of place, or more than one', async () => {
      for (const params of [{}, { commune: sandbox.communeNis, organizationId: mosque.id }] as FeedSearch[]) {
        await expectInvalidParameter(
          await request.get(FEED, { params }),
          'location',
          'exactly one of commune, lat/lon and organizationId is required',
        );
      }
      await expectInvalidParameters(await request.get(FEED, { params: { organizationId: 'not-a-uuid' } }), [
        'organizationId',
      ]);
    });

    await test.step('an unknown organization, well formed: an empty list', async () => {
      const response = await request.get(FEED, { params: { organizationId: randomUUID() } });
      expect(response.status()).toBe(200);
      expect(await response.json()).toEqual({ data: [], pagination: { nextCursor: null, hasMore: false } });
    });
  });
});

test.describe('GET /api/v1/internal/announcements/{shortId}, the page (M2-21, section 4; ADR 0005, points 2 and 3)', () => {
  test('ADR 0005 answers 200 with the name, 410 once withdrawn, and one identical 404 for every other case', async ({
    request,
    portal,
    directory,
    db,
  }) => {
    const mosque = await portal.mosque();
    const cemetery = await directory.cemetery({ label: 'Cimetière Fictif de la page' });
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const deceasedName = fictitiousName();
    const prayerDate = addDays(todayInBrussels(), 2);
    const named = await portal.publish(
      publisher,
      announcementBody(mosque.id, {
        ...CONSENT,
        deceasedName,
        prayerDate,
        prayer: 'ASR',
        estimatedTime: '16:00',
        gender: 'FEMALE',
        burial: { kind: 'CEMETERY', cemeteryKey: cemetery.key },
        ceremonyLanguage: 'ar',
      }),
    );
    const { id, shortId } = idsOf(named);

    await test.step('200: the view of the page, with the name before its end, never cached', async () => {
      expect(await pageView(request, shortId)).toEqual({
        deceasedName,
        gender: 'FEMALE',
        mosque: {
          id: mosque.id,
          name: mosque.name,
          address: E2E_ADDRESS,
          location: {
            lat: expect.closeTo(directory.sandbox.center.lat, 5),
            lon: expect.closeTo(directory.sandbox.center.lon, 5),
          },
        },
        prayerDate,
        prayer: 'ASR',
        estimatedTime: '16:00',
        burial: { kind: 'CEMETERY', cemetery: { key: cemetery.key, name: cemetery.name }, country: null },
        ceremonyLanguage: 'ar',
        nameVisibleUntil: brusselsMidnight(addDays(prayerDate, 2)),
        expiresAt: brusselsMidnight(addDays(prayerDate, 7)),
        corrected: false,
      });
    });

    await test.step('a correction shows as corrected, without a date', async () => {
      const response = await request.patch(`${PUBLISHER_ANNOUNCEMENTS}/${id}`, {
        headers: publisher.headers,
        data: { estimatedTime: '16:15' },
      });
      expect(response.status(), await response.text()).toBe(200);
      expect(await pageView(request, shortId)).toMatchObject({ estimatedTime: '16:15', corrected: true });
    });

    await test.step('410 once withdrawn, until the end of the announcement', async () => {
      const withdrawal = await request.post(`${PUBLISHER_ANNOUNCEMENTS}/${id}/withdrawal`, {
        headers: publisher.headers,
      });
      expect(withdrawal.status(), await withdrawal.text()).toBe(200);
      await expectPageGone(request, shortId);
    });

    await test.step('the same 404 for a draft, an expired row, an unknown or malformed id, and a missing or wrong header', async () => {
      const draft = await insertAnnouncement(db, mosque.id, 'DRAFT');
      const expired = await insertAnnouncement(db, mosque.id, 'EXPIRED');
      const live = idsOf(await portal.publish(publisher, announcementBody(mosque.id)));
      const cases: [string, string, Record<string, string> | undefined][] = [
        ['a draft', draft.shortId, undefined],
        ['an expired announcement', expired.shortId, undefined],
        ['an unknown short id', randomShortId(), undefined],
        ['a short id of 9 characters', randomShortId().slice(0, 9), undefined],
        ['a short id of 11 characters', `${randomShortId()}x`, undefined],
        ['a short id with a hyphen', `${randomShortId().slice(0, 9)}-`, undefined],
        ['a live announcement without the internal header', live.shortId, {}],
        ['a live announcement with a wrong internal header', live.shortId, { 'x-janaza-internal-token': 'wrong' }],
      ];
      for (const [name, caseShortId, headers] of cases) {
        expect(await pageNotFound(request, caseShortId, headers), name).toEqual(PAGE_NOT_FOUND);
      }
    });
  });
});

test.describe('The private log of a publisher (M2-21, section 5; C5, P6)', () => {
  test('P6 C5 lists the announcements of the publishing organization only, a withdrawn one without name, never withdrawalUrl', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const funeralHome = await portal.funeralHome();
    const mosquePublisher = await portal.seedPublisher(mosque, { trusted: true });
    const funeralPublisher = await portal.seedPublisher(
      { id: funeralHome.id, type: 'FUNERAL_HOME' },
      { trusted: true },
    );
    const admin = await portal.admin();
    const tomorrow = addDays(todayInBrussels(), 1);
    const [mosqueName, withdrawnName, funeralName] = [fictitiousName(), fictitiousName(), fictitiousName()];
    const own = idsOf(
      await portal.publish(
        mosquePublisher,
        announcementBody(mosque.id, { ...CONSENT, deceasedName: mosqueName, prayerDate: addDays(tomorrow, 1) }),
      ),
    );
    const withdrawn = idsOf(
      await portal.publish(
        mosquePublisher,
        announcementBody(mosque.id, { ...CONSENT, deceasedName: withdrawnName, prayerDate: tomorrow, prayer: 'ASR' }),
      ),
    );
    const withdrawal = await request.post(`${PUBLISHER_ANNOUNCEMENTS}/${withdrawn.id}/withdrawal`, {
      headers: mosquePublisher.headers,
    });
    expect(withdrawal.status(), await withdrawal.text()).toBe(200);
    const atTheMosque = idsOf(
      await portal.publish(
        funeralPublisher,
        announcementBody(mosque.id, { ...CONSENT, deceasedName: funeralName, prayerDate: tomorrow }, funeralHome.id),
      ),
    );

    await test.step('the mosque sees its own announcements, never the one a funeral home published at its prayer', async () => {
      const log = await privateLog(request, mosquePublisher);

      expect(log.data.map((item) => item.id)).toEqual([own.id, withdrawn.id]);
      expect(log.text).not.toContain(funeralName);
      expect(log.text).not.toContain(atTheMosque.shortId);
      expect(log.text).not.toContain('withdrawalUrl');
      expect(log.data[0]).toMatchObject({ status: 'PUBLISHED', deceasedName: mosqueName });
      expect(log.data[1]).toMatchObject({
        status: 'WITHDRAWN',
        withdrawnBy: 'PUBLISHER',
        deceasedName: null,
        gender: null,
        prayerDate: tomorrow,
        prayer: 'ASR',
        mosque: expect.objectContaining({ id: mosque.id, name: mosque.name }),
      });
      expect(log.text).not.toContain(withdrawnName);
      const detail = await request.get(`${PUBLISHER_ANNOUNCEMENTS}/${atTheMosque.id}`, {
        headers: mosquePublisher.headers,
      });
      expect(detail.status(), await detail.text()).toBe(404);
    });

    await test.step('filters: its status only; another organization gives an empty list', async () => {
      expect((await privateLog(request, mosquePublisher, { status: 'WITHDRAWN' })).data.map((item) => item.id)).toEqual(
        [withdrawn.id],
      );
      expect((await privateLog(request, mosquePublisher, { organizationId: funeralHome.id })).data).toEqual([]);
    });

    await test.step('the funeral home sees the announcement it published, and not the mosque’s', async () => {
      const log = await privateLog(request, funeralPublisher);
      expect(log.data.map((item) => [item.id, item.deceasedName])).toEqual([[atTheMosque.id, funeralName]]);
      const detail = await request.get(`${PUBLISHER_ANNOUNCEMENTS}/${own.id}`, { headers: funeralPublisher.headers });
      expect(detail.status(), await detail.text()).toBe(404);
    });

    await test.step('a withdrawal by the team tells the publishing funeral home, never the mosque (P6)', async () => {
      const response = await request.post(`${ADMIN_ANNOUNCEMENTS}/${atTheMosque.id}/withdrawal`, {
        headers: admin.headers,
      });
      expect(response.status(), await response.text()).toBe(200);
      const inbox = async (publisher: SignedIn) =>
        (
          await getAllPages<{ announcement: { id: string } }>(
            request,
            PUBLISHER_NOTIFICATIONS,
            { limit: 100 },
            { headers: publisher.headers },
          )
        ).flatMap((page) => page.data.map((notification) => notification.announcement.id));
      expect(await inbox(funeralPublisher)).toEqual([atTheMosque.id]);
      expect(await inbox(mosquePublisher)).toEqual([]);
      const { rows } = await db.query<{ organization_id: string }>(
        'select organization_id from internal_notification where announcement_id = $1',
        [atTheMosque.id],
      );
      expect(rows).toEqual([{ organization_id: funeralHome.id }]);
    });
  });
});

test.describe('Headers of the API (M2-21, section 9; ADR 0004, point 11; ADR 0005, point 4)', () => {
  test('ADR 0005 X-Robots-Tag noindex on a public route, the page, an admin route, a 401, a 404 and a firewall refusal', async ({
    request,
    portal,
    directory,
  }) => {
    const admin = await portal.admin();
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const { shortId } = idsOf(await portal.publish(publisher, announcementBody(mosque.id)));
    const answers = [
      {
        name: 'the public feed',
        response: await request.get(FEED, { params: { commune: directory.sandbox.communeNis } }),
        status: 200,
      },
      { name: 'the internal page', response: await internalPage(request, shortId), status: 200 },
      { name: 'an admin route', response: await request.get(ADMIN_REPORTS, { headers: admin.headers }), status: 200 },
      { name: 'an admin route without a token', response: await request.get(ADMIN_REPORTS), status: 401 },
      {
        name: 'an unknown route, signed in',
        response: await request.get('/api/v1/no-such-route', { headers: admin.headers }),
        status: 404,
      },
      { name: 'a URL the firewall refuses', response: await request.get('/api/v1//internal/withdrawals'), status: 400 },
    ];

    for (const { name, response, status } of answers) {
      expect(response.status(), name).toBe(status);
      expect(response.headers()['x-robots-tag'], name).toBe('noindex');
    }
    for (const { name, response } of answers.slice(0, 2)) {
      expect(response.headers()['cache-control'], `${name} is never cached`).toBe(NO_STORE_CACHE_CONTROL);
    }
  });
});

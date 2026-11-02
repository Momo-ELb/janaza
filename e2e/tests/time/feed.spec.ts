import { FEED, type FeedItem } from '../../support/announcements';
import type { Page } from '../../support/api';
import { drivenNow, moveClockPast, resetBackendClock, resetClock } from '../../support/clock';
import { expect, test } from '../../support/fixtures';
import { announcementBody, brusselsMidnight } from '../../support/publishers';
import { addDays, dateInBrussels } from '../../support/time';

// The public feed lists today's prayers and the later ones only, whatever the cursor (M2-21 spec, section 3; C3,
// pre-mortem 4): a cursor taken the day before never makes it list yesterday's prayers. The clock is driven across
// midnight in Brussels between two pages (support/clock.ts).

test.beforeEach(async ({ request }) => {
  await resetClock(request);
});

test.afterAll(async () => {
  await resetBackendClock();
});

test.describe('Public feed across midnight, clock driven (M2-21, section 3)', () => {
  test('C3 a cursor taken the day before lists no prayer of yesterday on the next page', async ({
    request,
    portal,
    directory,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const tomorrow = addDays(dateInBrussels(drivenNow()), 1);
    const dayAfter = addDays(tomorrow, 1);
    for (const [prayerDate, prayer] of [
      [tomorrow, 'DHUHR'],
      [tomorrow, 'ASR'],
      [dayAfter, 'FAJR'],
    ] as const) {
      await portal.publish(publisher, announcementBody(mosque.id, { prayerDate, prayer }));
    }
    const search = { commune: directory.sandbox.communeNis, limit: 1 };

    const first = await request.get(FEED, { params: search });
    expect(first.status(), await first.text()).toBe(200);
    const page = (await first.json()) as Page<FeedItem>;
    expect(page.data.map(({ prayerDate, prayer }) => `${prayerDate} ${prayer}`)).toEqual([`${tomorrow} DHUHR`]);
    const cursor = page.pagination.nextCursor ?? '';
    expect(cursor).not.toBe('');

    await moveClockPast(request, brusselsMidnight(dayAfter));

    const next = await request.get(FEED, { params: { ...search, cursor, limit: 10 } });
    expect(next.status(), await next.text()).toBe(200);
    const after = (await next.json()) as Page<FeedItem>;
    expect(after.data.map(({ prayerDate, prayer }) => `${prayerDate} ${prayer}`)).toEqual([`${dayAfter} FAJR`]);
    expect(after.pagination).toEqual({ nextCursor: null, hasMore: false });
  });
});

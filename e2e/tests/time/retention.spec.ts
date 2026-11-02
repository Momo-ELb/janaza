import { randomUUID } from 'node:crypto';

import type { APIRequestContext } from '@playwright/test';
import type { Pool } from 'pg';

import {
  ADMIN_ANNOUNCEMENTS,
  CONSENT,
  idsOf,
  notificationRows,
  PAGE_NOT_FOUND,
  pageNotFound,
  pageView,
  randomShortId,
  readFeed,
  reportAnnouncement,
} from '../../support/announcements';
import {
  drivenNow,
  moveClockPast,
  MAX_OFFSET_SECONDS,
  resetBackendClock,
  resetClock,
  runRetentionPass,
  setClockOffset,
  signInAgain,
} from '../../support/clock';
import { E2E_COMMENT_MARKER } from '../../support/db';
import { expect, test } from '../../support/fixtures';
import {
  announcementBody,
  announcementRow,
  auditRows,
  brusselsMidnight,
  fictitiousName,
  PUBLISHER_ANNOUNCEMENTS,
  type PublisherAnnouncementView,
  randomLetters,
  type SignedIn,
} from '../../support/publishers';
import { addDays, addMonths, dateInBrussels } from '../../support/time';

// The deadlines of an announcement, with the backend's clock driven (M2-23 spec, sections 2 and 3; C5, E3, N5; ADR 0003,
// points 6 to 8): the end of the name the day after the prayer, the expiry and purge at J+7, the postponement, the private
// log of 12 months, and the audit trail of 12 months. Each test publishes its announcements at the real time, then moves
// the clock forward; each move runs one pass of the hourly job at the new time (support/clock.ts). The clock is set back
// to the real time before each test and after the file.

test.beforeEach(async ({ request }) => {
  await resetClock(request);
});

test.afterAll(async () => {
  await resetBackendClock();
});

/** The ISO date `days` after today in Brussels at the driven time. */
function drivenDate(days: number): string {
  return addDays(dateInBrussels(drivenNow()), days);
}

/** The columns a withdrawal or an expiry purges (V10, announcement_purged_row). */
const PURGED_COLUMNS = [
  'deceased_display',
  'gender',
  'withdrawal_token_hash',
  'burial_cemetery_key',
  'repatriation_country',
  'ceremony_language',
  'estimated_time',
];

/**
 * Runs `work` while another transaction holds the announcement's row: the hourly job skips a row it cannot lock (FOR
 * UPDATE SKIP LOCKED) and leaves it to the next pass. What `work` sees is what the views show without the job.
 */
async function whileTheJobCannotTouch(db: Pool, id: string, work: () => Promise<void>): Promise<void> {
  const client = await db.connect();
  try {
    await client.query('begin');
    await client.query('select id from announcement where id = $1 for no key update', [id]);
    await work();
  } finally {
    await client.query('rollback');
    client.release();
  }
}

async function publisherView(
  request: APIRequestContext,
  publisher: SignedIn,
  id: string,
): Promise<PublisherAnnouncementView> {
  const response = await request.get(`${PUBLISHER_ANNOUNCEMENTS}/${id}`, { headers: publisher.headers });
  expect(response.status(), await response.text()).toBe(200);
  return (await response.json()) as PublisherAnnouncementView;
}

async function adminView(request: APIRequestContext, admin: SignedIn, id: string): Promise<PublisherAnnouncementView> {
  const response = await request.get(`${ADMIN_ANNOUNCEMENTS}/${id}`, { headers: admin.headers });
  expect(response.status(), await response.text()).toBe(200);
  return (await response.json()) as PublisherAnnouncementView;
}

async function reportRow(
  db: Pool,
  id: string,
): Promise<{ comment: string | null; purged_at: Date | null } | undefined> {
  const { rows } = await db.query<{ comment: string | null; purged_at: Date | null }>(
    'select comment, purged_at from report where id = $1',
    [id],
  );
  return rows[0];
}

async function announcementExists(db: Pool, id: string): Promise<boolean> {
  const { rows } = await db.query('select 1 from announcement where id = $1', [id]);
  return rows.length === 1;
}

test.describe('Deadlines of an announcement, clock driven (M2-23, section 3)', () => {
  test('C5-nom the name ends a minute after nameVisibleUntil: the views hide it before the job, the job erases it and the comments', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const admin = await portal.admin();
    const deceasedName = fictitiousName();
    const published = await portal.publish(
      publisher,
      announcementBody(mosque.id, { ...CONSENT, deceasedName, prayerDate: drivenDate(1) }),
    );
    const { id, shortId } = idsOf(published);
    const comment = `${deceasedName} (${E2E_COMMENT_MARKER}${randomLetters(8)})`;
    const reportId = await reportAnnouncement(request, shortId, 'WRONG_INFO', comment);
    expect(published.announcement.nameVisibleUntil).toBe(brusselsMidnight(drivenDate(3)));

    await test.step('before nameVisibleUntil, the page shows the name', async () => {
      expect((await pageView(request, shortId)).deceasedName).toBe(deceasedName);
    });

    await test.step('a minute after it, the page, publisher and admin views hide the name before the job ends it', async () => {
      await whileTheJobCannotTouch(db, id, async () => {
        await moveClockPast(request, published.announcement.nameVisibleUntil);
        await signInAgain(publisher, admin);

        expect((await pageView(request, shortId)).deceasedName).toBeNull();
        expect((await publisherView(request, publisher, id)).deceasedName).toBeNull();
        expect((await adminView(request, admin, id)).deceasedName).toBeNull();
        expect((await announcementRow(db, id)).deceased_display, 'the job has not run on the row').toBe(deceasedName);
      });
    });

    await test.step('the next pass erases deceased_display, keeps consent_name, and purges the comment (S1)', async () => {
      const { pass } = await runRetentionPass(request);

      expect(pass.namesEnded).toBeGreaterThanOrEqual(1);
      expect(pass.reportCommentsPurged).toBeGreaterThanOrEqual(1);
      const row = await announcementRow(db, id);
      expect(row).toMatchObject({ deceased_display: null, consent_name: true, status: 'PUBLISHED', purged_at: null });
      expect(row.text).not.toContain(deceasedName);
      const report = await reportRow(db, reportId);
      expect(report?.comment).toBeNull();
      expect(report?.purged_at).not.toBeNull();
      const ended = (await auditRows(db, id)).at(-1);
      expect(ended).toMatchObject({
        action: 'ANNOUNCEMENT_ANONYMISED',
        actor_kind: 'SYSTEM',
        changed_fields: ['deceased_display'],
      });
      expect(ended?.text).not.toContain(deceasedName);
      expect((await pageView(request, shortId)).deceasedName, 'still published, anonymous').toBeNull();
    });
  });

  test('C5-expiration a minute after expiresAt: page 404, row EXPIRED and purged, kept without name in the private log', async ({
    request,
    portal,
    db,
    directory,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const deceasedName = fictitiousName();
    const published = await portal.publish(
      publisher,
      announcementBody(mosque.id, {
        ...CONSENT,
        deceasedName,
        prayerDate: drivenDate(1),
        prayer: 'ASR',
        estimatedTime: '15:10',
        ceremonyLanguage: 'ar',
      }),
    );
    const { id, shortId } = idsOf(published);
    expect(published.announcement.expiresAt).toBe(brusselsMidnight(drivenDate(8)));

    const { pass } = await moveClockPast(request, published.announcement.expiresAt);

    expect(pass.expired).toBeGreaterThanOrEqual(1);
    await signInAgain(publisher);

    await test.step('the page answers the 404 of an unknown short id', async () => {
      expect(await pageNotFound(request, shortId)).toEqual(PAGE_NOT_FOUND);
      expect(await pageNotFound(request, randomShortId())).toEqual(PAGE_NOT_FOUND);
    });

    await test.step('the row is EXPIRED and purged; the date, the prayer and the mosque stay', async () => {
      const row = await announcementRow(db, id);
      expect(row).toMatchObject({
        status: 'EXPIRED',
        prayer: 'ASR',
        mosque_id: mosque.id,
        burial_kind: 'UNKNOWN',
        consent_name: true,
      });
      expect(row.purged_at).not.toBeNull();
      for (const column of PURGED_COLUMNS) expect(row[column], column).toBeNull();
      expect(row.text).not.toContain(deceasedName);
    });

    await test.step('the private log lists it without name, with its date, prayer and mosque, never a withdrawal link', async () => {
      const response = await request.get(PUBLISHER_ANNOUNCEMENTS, { headers: publisher.headers });
      expect(response.status(), await response.text()).toBe(200);
      const text = await response.text();
      expect(text).not.toContain(deceasedName);
      expect(text).not.toContain('withdrawalUrl');
      const { data } = (await response.json()) as { data: PublisherAnnouncementView[] };
      expect(data).toEqual([
        expect.objectContaining({
          id,
          status: 'EXPIRED',
          deceasedName: null,
          gender: null,
          estimatedTime: null,
          ceremonyLanguage: null,
          prayerDate: published.announcement.prayerDate,
          prayer: 'ASR',
          mosque: expect.objectContaining({ id: mosque.id, name: mosque.name }),
        }),
      ]);
    });

    await test.step('the public feed no longer lists it', async () => {
      expect((await readFeed(request, { commune: directory.sandbox.communeNis })).items).toEqual([]);
    });
  });

  test('C5-report postponed by 3 days: alive past its old expiresAt, anonymous, its deadlines moved, then expired at the new one', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const deceasedName = fictitiousName();
    const published = await portal.publish(
      publisher,
      announcementBody(mosque.id, { ...CONSENT, deceasedName, prayerDate: drivenDate(1) }),
    );
    const { id, shortId } = idsOf(published);
    const before = published.announcement;

    const postponed = await test.step('the publisher postpones the prayer by 3 days', async () => {
      const response = await request.patch(`${PUBLISHER_ANNOUNCEMENTS}/${id}`, {
        headers: publisher.headers,
        data: { prayerDate: addDays(before.prayerDate, 3) },
      });

      expect(response.status(), await response.text()).toBe(200);
      const view = (await response.json()) as PublisherAnnouncementView;
      expect(view).toMatchObject({
        prayerDate: addDays(before.prayerDate, 3),
        nameVisibleUntil: brusselsMidnight(addDays(before.prayerDate, 5)),
        expiresAt: brusselsMidnight(addDays(before.prayerDate, 10)),
      });
      expect((await auditRows(db, id)).at(-1)).toMatchObject({
        action: 'ANNOUNCEMENT_POSTPONED',
        changed_fields: ['prayer_date'],
      });
      return view;
    });

    await test.step('a minute after the old expiresAt: still published, anonymous since its new name end', async () => {
      const { pass } = await moveClockPast(request, before.expiresAt);

      expect(pass.namesEnded).toBeGreaterThanOrEqual(1);
      const page = await pageView(request, shortId);
      expect(page).toMatchObject({
        deceasedName: null,
        prayerDate: postponed.prayerDate,
        nameVisibleUntil: postponed.nameVisibleUntil,
        expiresAt: postponed.expiresAt,
      });
      expect(await announcementRow(db, id)).toMatchObject({
        status: 'PUBLISHED',
        deceased_display: null,
        purged_at: null,
      });
    });

    await test.step('a minute after the new expiresAt: page 404, row EXPIRED and purged', async () => {
      const { pass } = await moveClockPast(request, postponed.expiresAt);

      expect(pass.expired).toBeGreaterThanOrEqual(1);
      expect(await pageNotFound(request, shortId)).toEqual(PAGE_NOT_FOUND);
      const row = await announcementRow(db, id);
      expect(row.status).toBe('EXPIRED');
      expect(row.purged_at).not.toBeNull();
    });
  });

  test('C5-journal the private log is kept until 12 months after the prayer date, then deleted with its reports in cascade', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const admin = await portal.admin();
    const deceasedName = fictitiousName();
    const prayerDate = drivenDate(1);
    const published = await portal.publish(
      publisher,
      announcementBody(mosque.id, { ...CONSENT, deceasedName, prayerDate }),
    );
    const { id, shortId } = idsOf(published);

    // The report is written on the evening of the prayer: its own deadline (12 months after its creation) then falls on
    // the evening of the day the private log ends, so that only the cascade can delete it that morning.
    const reportId =
      await test.step('on the evening of the prayer, a report, and an anonymisation by the team', async () => {
        await moveClockPast(request, brusselsMidnight(prayerDate), 22 * 3_600);
        await signInAgain(publisher, admin);
        const report = await reportAnnouncement(
          request,
          shortId,
          'WRONG_INFO',
          `${deceasedName} (${E2E_COMMENT_MARKER}${randomLetters(8)})`,
        );
        const anonymised = await request.post(`${ADMIN_ANNOUNCEMENTS}/${id}/anonymisation`, { headers: admin.headers });
        expect(anonymised.status(), await anonymised.text()).toBe(200);
        expect((await notificationRows(db, id)).map(({ audience, kind }) => `${audience} ${kind}`)).toEqual([
          'TEAM ANNOUNCEMENT_REPORTED',
          'ORGANIZATION ANNOUNCEMENT_ANONYMISED',
        ]);
        return report;
      });

    const lastDay = addMonths(prayerDate, 12);

    await test.step('the day before the end: purged and kept, without name; its notifications gone after 90 days', async () => {
      const { pass } = await moveClockPast(request, brusselsMidnight(addDays(lastDay, -1)));
      await signInAgain(admin);

      expect(pass.expired).toBeGreaterThanOrEqual(1);
      expect(pass.notificationsDeleted).toBeGreaterThanOrEqual(2);
      const view = await adminView(request, admin, id);
      expect(view).toMatchObject({ status: 'EXPIRED', deceasedName: null, prayerDate });
      expect(await reportRow(db, reportId)).toEqual({ comment: null, purged_at: expect.any(Date) });
      expect(await notificationRows(db, id)).toEqual([]);
    });

    await test.step('the day itself, 12 months after the prayer date: the row is deleted, its report in cascade', async () => {
      const { pass } = await moveClockPast(request, brusselsMidnight(lastDay));
      await signInAgain(admin);

      expect(pass.privateLogDeleted).toBeGreaterThanOrEqual(1);
      expect(await announcementExists(db, id)).toBe(false);
      expect(await reportRow(db, reportId), 'deleted with its announcement').toBeUndefined();
      const response = await request.get(`${ADMIN_ANNOUNCEMENTS}/${id}`, { headers: admin.headers });
      expect(response.status(), await response.text()).toBe(404);
      expect((await auditRows(db, id)).at(-1)).toMatchObject({ action: 'ANNOUNCEMENT_DELETED', actor_kind: 'SYSTEM' });
    });
  });

  test('E3-audit an audit row 13 months old goes at the next pass; a recent one stays, even with the clock 400 days ahead', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const { id } = idsOf(await portal.publish(publisher, announcementBody(mosque.id, { prayerDate: drivenDate(1) })));
    const [recent] = await auditRows(db, id);
    expect(recent?.action).toBe('ANNOUNCEMENT_PUBLISHED');
    const oldTarget = randomUUID();
    // The append-only trigger of audit_log refuses an update and the deletion of a row younger than 12 months, never an
    // insertion: a row already old, as after 13 months of operation (M2-20 spec, section 8).
    await db.query(
      `insert into audit_log (occurred_at, actor_kind, action, target_kind, target_id, changed_fields)
       values (now() - interval '13 months', 'SYSTEM', 'ANNOUNCEMENT_EXPIRED', 'ANNOUNCEMENT', $1, '{status}')`,
      [oldTarget],
    );

    await test.step('the next pass, at the real time, deletes the row older than 12 months', async () => {
      const { pass } = await runRetentionPass(request);

      expect(pass.auditDeleted).toBeGreaterThanOrEqual(1);
      expect(await auditRows(db, oldTarget)).toEqual([]);
      expect((await auditRows(db, id))[0]?.action).toBe('ANNOUNCEMENT_PUBLISHED');
    });

    await test.step('400 days ahead, the step does not fail and keeps the recent row: the database clock bounds it', async () => {
      const { pass } = await setClockOffset(request, MAX_OFFSET_SECONDS);

      expect(pass.failedSteps).toBe(0);
      expect(pass.privateLogDeleted, 'the announcement itself is gone by then').toBeGreaterThanOrEqual(1);
      expect(await announcementExists(db, id)).toBe(false);
      expect((await auditRows(db, id)).map((row) => row.action)).toEqual(
        expect.arrayContaining(['ANNOUNCEMENT_PUBLISHED', 'ANNOUNCEMENT_EXPIRED', 'ANNOUNCEMENT_DELETED']),
      );
    });
  });
});

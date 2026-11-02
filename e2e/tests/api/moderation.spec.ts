import { randomUUID } from 'node:crypto';

import type { APIRequestContext } from '@playwright/test';
import type { Pool } from 'pg';

import {
  ADMIN_ANNOUNCEMENTS,
  ADMIN_NOTIFICATIONS,
  ADMIN_REPORTS,
  CONSENT,
  idsOf,
  INTERNAL_WITHDRAWALS,
  NOTIFICATION_COLUMNS,
  notificationRows,
  PUBLISHER_NOTIFICATIONS,
  reportAnnouncement,
  withdrawalToken,
} from '../../support/announcements';
import { expectProblem, getAllPages } from '../../support/api';
import { E2E_COMMENT_MARKER } from '../../support/db';
import { internalHeaders } from '../../support/env';
import { expect, test } from '../../support/fixtures';
import {
  announcementBody,
  auditRows,
  fictitiousName,
  PUBLISHER_ANNOUNCEMENTS,
  type PublisherAnnouncementView,
  randomLetters,
  type SignedIn,
} from '../../support/publishers';
import { REPORTS } from '../../support/report-budget';
import { addDays, ISO_UTC_INSTANT, todayInBrussels } from '../../support/time';

// The moderation by the team (M2-21 spec, sections 6 to 8; E1, F3, S1, C6, N9, P6, P12): the queue of the review a
// posteriori, the queue of the reports and the team's decision, which erases the comment of a report on an announcement,
// and the internal notifications of the team and of the publishers. The team's lists are global: each test finds its own
// rows in them by their ids, and creates whatever it needs.

interface AdminReportView {
  id: string;
  type: string;
  status: string;
  comment: string | null;
  target: {
    kind: 'ORGANIZATION' | 'CEMETERY' | 'ANNOUNCEMENT';
    organizationId: string | null;
    cemeteryKey: string | null;
    announcement: Record<string, unknown> | null;
  };
  createdAt: string;
  reviewedAt: string | null;
  expiresAt: string;
  purgedAt: string | null;
}

interface NotificationView {
  id: string;
  kind: string;
  createdAt: string;
  readAt: string | null;
  reportId?: string | null;
  announcement: { id: string };
}

/** Every item of a list of the team or of a publisher, page after page, 100 a page. */
// eslint-disable-next-line @typescript-eslint/no-unnecessary-type-parameters -- the caller names the items it reads.
async function everyItem<T>(
  request: APIRequestContext,
  route: string,
  user: SignedIn,
  params: Record<string, string> = {},
): Promise<{ items: T[]; text: string }> {
  const pages = await getAllPages<T>(
    request,
    route,
    { ...params, limit: 100 },
    { headers: user.headers, maxPages: 20 },
  );
  return { items: pages.flatMap((page) => page.data), text: JSON.stringify(pages) };
}

async function queue(
  request: APIRequestContext,
  admin: SignedIn,
  params: Record<string, string>,
): Promise<PublisherAnnouncementView[]> {
  return (await everyItem<PublisherAnnouncementView>(request, ADMIN_ANNOUNCEMENTS, admin, params)).items;
}

async function adminView(request: APIRequestContext, admin: SignedIn, id: string): Promise<PublisherAnnouncementView> {
  const response = await request.get(`${ADMIN_ANNOUNCEMENTS}/${id}`, { headers: admin.headers });
  expect(response.status(), await response.text()).toBe(200);
  return (await response.json()) as PublisherAnnouncementView;
}

async function reportRow(db: Pool, id: string): Promise<{ comment: string | null; purged_at: Date | null }> {
  const { rows } = await db.query<{ comment: string | null; purged_at: Date | null }>(
    'select comment, purged_at from report where id = $1',
    [id],
  );
  const [row] = rows;
  if (!row) throw new Error('No report row with this id');
  return row;
}

/** A report on an organization of the directory, with a comment: its id. */
async function directoryReport(request: APIRequestContext, organizationId: string, comment: string): Promise<string> {
  const response = await request.post(REPORTS, { data: { organizationId, type: 'WRONG_INFO', comment } });
  expect(response.status(), await response.text()).toBe(201);
  return ((await response.json()) as { id: string }).id;
}

function decide(request: APIRequestContext, admin: SignedIn, id: string, status: string) {
  return request.post(`${ADMIN_REPORTS}/${id}/decision`, { headers: admin.headers, data: { status } });
}

test.describe('The review a posteriori (M2-21, section 6; E1)', () => {
  test('E1 lists the published announcements not reviewed, reviews each once, and takes one back after a spelling correction', async ({
    request,
    portal,
    db,
  }) => {
    const admin = await portal.admin();
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const tomorrow = addDays(todayInBrussels(), 1);
    const deceasedName = fictitiousName();
    const named = idsOf(
      await portal.publish(publisher, announcementBody(mosque.id, { ...CONSENT, deceasedName, prayerDate: tomorrow })),
    );
    const anonymous = idsOf(
      await portal.publish(publisher, announcementBody(mosque.id, { prayerDate: tomorrow, prayer: 'ASR' })),
    );
    const ofTheMosque = { mosqueId: mosque.id };
    // The spelling as corrected by the publisher: another fictitious name, which the API takes as a correction.
    const respelled = fictitiousName();

    await test.step('the queue holds both, with the name for the team, the publisher and the organization', async () => {
      const items = await queue(request, admin, { ...ofTheMosque, reviewed: 'false' });

      expect(items.map((item) => item.id).sort()).toEqual([named.id, anonymous.id].sort());
      for (const item of items) expect(item).toMatchObject({ status: 'PUBLISHED', reviewedAt: null });
      expect(items.find((item) => item.id === named.id)).toMatchObject({
        deceasedName,
        publisherId: publisher.id,
        organization: { id: mosque.id, type: 'MOSQUE', name: mosque.name },
      });
    });

    const reviewedAt =
      await test.step('a review sets reviewedAt and is audited; a second one writes nothing', async () => {
        const response = await request.post(`${ADMIN_ANNOUNCEMENTS}/${named.id}/review`, { headers: admin.headers });
        expect(response.status(), await response.text()).toBe(200);
        const view = (await response.json()) as PublisherAnnouncementView;
        expect(view.reviewedAt).toMatch(ISO_UTC_INSTANT);
        const audited = await auditRows(db, named.id);
        expect(audited.at(-1)).toMatchObject({ action: 'ANNOUNCEMENT_REVIEWED', actor_kind: 'ACCOUNT' });

        const again = await request.post(`${ADMIN_ANNOUNCEMENTS}/${named.id}/review`, { headers: admin.headers });
        expect(again.status(), await again.text()).toBe(200);
        expect(((await again.json()) as PublisherAnnouncementView).reviewedAt).toBe(view.reviewedAt);
        expect(await auditRows(db, named.id)).toHaveLength(audited.length);
        return view.reviewedAt;
      });

    await test.step('reviewed=false and reviewed=true split the announcements', async () => {
      expect((await queue(request, admin, { ...ofTheMosque, reviewed: 'false' })).map((item) => item.id)).toEqual([
        anonymous.id,
      ]);
      expect((await queue(request, admin, { ...ofTheMosque, reviewed: 'true' })).map((item) => item.id)).toEqual([
        named.id,
      ]);
      expect((await adminView(request, admin, named.id)).reviewedAt).toBe(reviewedAt);
    });

    await test.step('a spelling correction of the name puts it back in the queue', async () => {
      const response = await request.patch(`${PUBLISHER_ANNOUNCEMENTS}/${named.id}`, {
        headers: publisher.headers,
        data: { deceasedName: respelled },
      });
      expect(response.status(), await response.text()).toBe(200);

      expect((await adminView(request, admin, named.id)).reviewedAt).toBeNull();
      expect(
        (await queue(request, admin, { ...ofTheMosque, reviewed: 'false' })).map((item) => item.id).sort(),
      ).toEqual([named.id, anonymous.id].sort());
    });

    await test.step('search by short id, by mosque and date; a name is no search criterion and is ignored', async () => {
      expect((await queue(request, admin, { shortId: named.shortId })).map((item) => item.id)).toEqual([named.id]);
      const byDate = await queue(request, admin, { ...ofTheMosque, prayerDate: tomorrow });
      expect(byDate.map((item) => item.id).sort()).toEqual([named.id, anonymous.id].sort());
      expect(await queue(request, admin, { ...ofTheMosque, prayerDate: addDays(tomorrow, 1) })).toEqual([]);
      const withName = await queue(request, admin, { ...ofTheMosque, prayerDate: tomorrow, name: respelled });
      expect(withName.map((item) => item.id).sort()).toEqual(byDate.map((item) => item.id).sort());
    });

    await test.step('a withdrawn announcement cannot be reviewed (409); an unknown one is not found', async () => {
      const withdrawal = await request.post(`${PUBLISHER_ANNOUNCEMENTS}/${anonymous.id}/withdrawal`, {
        headers: publisher.headers,
      });
      expect(withdrawal.status(), await withdrawal.text()).toBe(200);

      await expectProblem(
        await request.post(`${ADMIN_ANNOUNCEMENTS}/${anonymous.id}/review`, { headers: admin.headers }),
        { status: 409, type: '/problems/conflict', title: 'Conflict' },
      );
      await expectProblem(
        await request.post(`${ADMIN_ANNOUNCEMENTS}/${randomUUID()}/review`, { headers: admin.headers }),
        { status: 404, type: '/problems/not-found', title: 'Not found' },
      );
    });
  });
});

test.describe('The reports, for the team (M2-21, section 7; F3, S1, P12)', () => {
  test('P12 F3 queues the reports on an announcement first, then the directory, oldest first, never with the name', async ({
    request,
    portal,
  }) => {
    const admin = await portal.admin();
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const deceasedName = fictitiousName();
    const published = await portal.publish(publisher, announcementBody(mosque.id, { ...CONSENT, deceasedName }));
    const { id, shortId } = idsOf(published);
    const tag = randomLetters(8);
    const directoryComment = `Fictif Témoin, la fiche est fausse (${E2E_COMMENT_MARKER}${tag})`;
    const announcementComment = `Fictif Témoin, la famille demande le retrait (${E2E_COMMENT_MARKER}${tag})`;
    const directoryId = await directoryReport(request, mosque.id, directoryComment);
    const announcementId = await reportAnnouncement(request, shortId, 'WITHDRAWAL_REQUEST', announcementComment);

    const pending = await everyItem<AdminReportView>(request, ADMIN_REPORTS, admin, { status: 'PENDING' });

    const kinds = pending.items.map((item) => item.target.kind);
    const firstOfTheDirectory = kinds.findIndex((kind) => kind !== 'ANNOUNCEMENT');
    expect(
      kinds.slice(firstOfTheDirectory === -1 ? kinds.length : firstOfTheDirectory),
      'no report on an announcement after the first report on the directory',
    ).not.toContain('ANNOUNCEMENT');
    const position = (reportId: string) => pending.items.findIndex((item) => item.id === reportId);
    expect(position(announcementId)).toBeGreaterThanOrEqual(0);
    expect(position(announcementId), 'the later report on an announcement comes first').toBeLessThan(
      position(directoryId),
    );
    expect(pending.text, 'the team opens the announcement to see the name').not.toContain(deceasedName);
    expect(pending.items[position(announcementId)]).toEqual({
      id: announcementId,
      type: 'WITHDRAWAL_REQUEST',
      status: 'PENDING',
      comment: announcementComment,
      target: {
        kind: 'ANNOUNCEMENT',
        organizationId: null,
        cemeteryKey: null,
        announcement: {
          id,
          shortId,
          mosque: { id: mosque.id, name: mosque.name },
          prayerDate: published.announcement.prayerDate,
          prayer: 'DHUHR',
          status: 'PUBLISHED',
        },
      },
      createdAt: expect.stringMatching(ISO_UTC_INSTANT),
      reviewedAt: null,
      expiresAt: published.announcement.expiresAt,
      purgedAt: null,
    });
    expect(pending.items[position(directoryId)]).toMatchObject({
      comment: directoryComment,
      target: { kind: 'ORGANIZATION', organizationId: mosque.id, announcement: null },
    });

    await test.step('the queue of one target', async () => {
      const announcements = await everyItem<AdminReportView>(request, ADMIN_REPORTS, admin, {
        status: 'PENDING',
        target: 'ANNOUNCEMENT',
      });
      expect(new Set(announcements.items.map((item) => item.target.kind))).toEqual(new Set(['ANNOUNCEMENT']));
      expect(announcements.items.map((item) => item.id)).toContain(announcementId);
      const directory = await everyItem<AdminReportView>(request, ADMIN_REPORTS, admin, {
        status: 'PENDING',
        target: 'DIRECTORY',
      });
      expect(directory.items.map((item) => item.target.kind)).not.toContain('ANNOUNCEMENT');
      expect(directory.items.map((item) => item.id)).toContain(directoryId);
    });
  });

  test('S1 the decision erases the comment of a report on an announcement, keeps a directory entry’s until the button', async ({
    request,
    portal,
    db,
  }) => {
    const admin = await portal.admin();
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const { shortId } = idsOf(await portal.publish(publisher, announcementBody(mosque.id)));
    const announcementTag = `${E2E_COMMENT_MARKER}${randomLetters(10)}`;
    const directoryTag = `${E2E_COMMENT_MARKER}${randomLetters(10)}`;
    const onAnnouncement = await reportAnnouncement(
      request,
      shortId,
      'FALSE_ANNOUNCEMENT',
      `Fictif Témoin (${announcementTag})`,
    );
    const onDirectory = await directoryReport(request, mosque.id, `Fictif Témoin (${directoryTag})`);
    const holding = async (tag: string) => {
      const { rows } = await db.query<{ count: number }>(
        'select count(*)::int as count from report where strpos(comment, $1) > 0',
        [tag],
      );
      return rows[0]?.count ?? 0;
    };

    await test.step('ACCEPTED on an announcement: the comment is gone from the base, purgedAt set, audited', async () => {
      const response = await decide(request, admin, onAnnouncement, 'ACCEPTED');

      expect(response.status(), await response.text()).toBe(200);
      const view = (await response.json()) as AdminReportView;
      expect(view).toMatchObject({ id: onAnnouncement, status: 'ACCEPTED', comment: null });
      expect(view.reviewedAt).toMatch(ISO_UTC_INSTANT);
      expect(view.purgedAt).toMatch(ISO_UTC_INSTANT);
      expect(await holding(announcementTag), `${announcementTag} is gone from the database`).toBe(0);
      expect((await reportRow(db, onAnnouncement)).purged_at).not.toBeNull();
      const [decided] = await auditRows(db, onAnnouncement);
      expect(decided).toMatchObject({ action: 'REPORT_DECIDED', actor_kind: 'ACCOUNT', target_kind: 'REPORT' });
      expect(decided?.changed_fields).toEqual(
        expect.arrayContaining(['status', 'reviewed_at', 'comment', 'purged_at']),
      );
      expect(decided?.text).not.toContain(announcementTag);
    });

    await test.step('a second decision is a conflict; a status other than ACCEPTED or REJECTED is refused', async () => {
      await expectProblem(await decide(request, admin, onAnnouncement, 'REJECTED'), {
        status: 409,
        type: '/problems/conflict',
        title: 'Conflict',
      });
      const pendingAgain = await decide(request, admin, onDirectory, 'PENDING');
      const problem = await expectProblem(pendingAgain, {
        status: 400,
        type: '/problems/invalid-parameter',
        title: 'Invalid parameter',
      });
      expect(problem.errors?.map((error) => error.parameter)).toEqual(['status']);
      await expectProblem(await decide(request, admin, randomUUID(), 'ACCEPTED'), {
        status: 404,
        type: '/problems/not-found',
        title: 'Not found',
      });
    });

    await test.step('REJECTED on a directory entry keeps the comment; the button erases it, twice with 204', async () => {
      const response = await decide(request, admin, onDirectory, 'REJECTED');
      expect(response.status(), await response.text()).toBe(200);
      expect(((await response.json()) as AdminReportView).comment).toBe(`Fictif Témoin (${directoryTag})`);
      expect(await holding(directoryTag)).toBe(1);

      for (let attempt = 1; attempt <= 2; attempt++) {
        const erased = await request.delete(`${ADMIN_REPORTS}/${onDirectory}/comment`, { headers: admin.headers });
        expect(erased.status(), await erased.text()).toBe(204);
      }
      expect(await holding(directoryTag)).toBe(0);
      expect((await reportRow(db, onDirectory)).purged_at).not.toBeNull();
      expect((await auditRows(db, onDirectory)).map((row) => row.action)).toEqual([
        'REPORT_DECIDED',
        'REPORT_COMMENT_ERASED',
      ]);
    });
  });
});

test.describe('The internal notifications (M2-21, section 8; C6, N9, P6)', () => {
  test('N9 P6 the team and the publishing organization each read their own notification, identifiers only, never across inboxes', async ({
    request,
    portal,
    db,
  }) => {
    const admin = await portal.admin();
    const mosque = await portal.mosque();
    const funeralHome = await portal.funeralHome();
    const mosquePublisher = await portal.seedPublisher(mosque, { trusted: true });
    const funeralPublisher = await portal.seedPublisher(
      { id: funeralHome.id, type: 'FUNERAL_HOME' },
      { trusted: true },
    );
    const deceasedName = fictitiousName();
    const published = await portal.publish(
      funeralPublisher,
      announcementBody(mosque.id, { ...CONSENT, deceasedName }, funeralHome.id),
    );
    const { id, shortId } = idsOf(published);
    const withdrawal = await request.post(INTERNAL_WITHDRAWALS, {
      headers: internalHeaders(),
      data: { token: withdrawalToken(published) },
    });
    expect(withdrawal.status(), await withdrawal.text()).toBe(204);
    const rows = await notificationRows(db, id);
    const team = rows.find((row) => row.audience === 'TEAM')?.id ?? '';
    const organization = rows.find((row) => row.audience === 'ORGANIZATION')?.id ?? '';
    expect(rows.map((row) => [row.audience, row.organization_id, row.kind])).toEqual([
      ['TEAM', null, 'ANNOUNCEMENT_WITHDRAWN'],
      ['ORGANIZATION', funeralHome.id, 'ANNOUNCEMENT_WITHDRAWN'],
    ]);
    const summary = {
      id,
      shortId,
      mosque: { id: mosque.id, name: mosque.name },
      prayerDate: published.announcement.prayerDate,
      prayer: 'DHUHR',
      status: 'WITHDRAWN',
    };

    await test.step('the team’s inbox: its notification, with the summary of the announcement and no text', async () => {
      const inbox = await everyItem<NotificationView>(request, ADMIN_NOTIFICATIONS, admin, { unread: 'true' });

      expect(inbox.items.find((item) => item.id === team)).toEqual({
        id: team,
        kind: 'ANNOUNCEMENT_WITHDRAWN',
        createdAt: expect.stringMatching(ISO_UTC_INSTANT),
        readAt: null,
        reportId: null,
        announcement: summary,
      });
      expect(inbox.items.map((item) => item.id)).not.toContain(organization);
      expect(inbox.text).not.toContain(deceasedName);
    });

    await test.step('the publishing organization’s inbox has its own; the mosque of the prayer has none (P6)', async () => {
      const inbox = await everyItem<NotificationView>(request, PUBLISHER_NOTIFICATIONS, funeralPublisher);
      expect(inbox.items).toEqual([
        {
          id: organization,
          kind: 'ANNOUNCEMENT_WITHDRAWN',
          createdAt: expect.stringMatching(ISO_UTC_INSTANT),
          readAt: null,
          announcement: summary,
        },
      ]);
      expect(inbox.text).not.toContain(deceasedName);
      expect((await everyItem<NotificationView>(request, PUBLISHER_NOTIFICATIONS, mosquePublisher)).items).toEqual([]);
    });

    await test.step('marking read: 404 from another inbox, 204 from its own, twice', async () => {
      const read = (route: string, user: SignedIn, notification: string) =>
        request.post(`${route}/${notification}/read`, { headers: user.headers });
      for (const [route, user, notification] of [
        [PUBLISHER_NOTIFICATIONS, mosquePublisher, organization],
        [PUBLISHER_NOTIFICATIONS, funeralPublisher, team],
        [ADMIN_NOTIFICATIONS, admin, organization],
      ] as const) {
        await expectProblem(await read(route, user, notification), {
          status: 404,
          type: '/problems/not-found',
          title: 'Not found',
        });
      }
      for (const [route, user, notification] of [
        [PUBLISHER_NOTIFICATIONS, funeralPublisher, organization],
        [PUBLISHER_NOTIFICATIONS, funeralPublisher, organization],
        [ADMIN_NOTIFICATIONS, admin, team],
      ] as const) {
        const response = await read(route, user, notification);
        expect(response.status(), await response.text()).toBe(204);
      }
      const [own] = (await everyItem<NotificationView>(request, PUBLISHER_NOTIFICATIONS, funeralPublisher)).items;
      expect(own?.readAt).toMatch(ISO_UTC_INSTANT);
      expect(
        (await everyItem<NotificationView>(request, PUBLISHER_NOTIFICATIONS, funeralPublisher, { unread: 'true' }))
          .items,
      ).toEqual([]);
    });

    await test.step('the table holds identifiers, a kind and timestamps: no column of free text', async () => {
      const { rows: columns } = await db.query<{ name: string }>(
        `select column_name as name from information_schema.columns
         where table_schema = current_schema() and table_name = 'internal_notification' order by column_name`,
      );
      expect(columns.map((column) => column.name)).toEqual(NOTIFICATION_COLUMNS);
      for (const { text } of await notificationRows(db, id)) expect(text).not.toContain(deceasedName);
    });
  });
});

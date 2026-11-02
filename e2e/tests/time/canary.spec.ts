import { mkdirSync, writeFileSync } from 'node:fs';
import path from 'node:path';

import type { APIRequestContext, APIResponse } from '@playwright/test';
import type { Pool } from 'pg';

import {
  ADMIN_ANNOUNCEMENTS,
  ADMIN_NOTIFICATIONS,
  ADMIN_REPORTS,
  CONSENT,
  expectNoTrace,
  feedSearches,
  idsOf,
  INTERNAL_WITHDRAWALS,
  internalPage,
  PUBLISHER_NOTIFICATIONS,
  readFeed,
  reportAnnouncement,
  withdrawalToken,
} from '../../support/announcements';
import { getAllPages } from '../../support/api';
import { drivenNow, moveClockPast, resetBackendClock, resetClock, signInAgain } from '../../support/clock';
import type { Sandbox } from '../../support/directory';
import { E2E_COMMENT_MARKER } from '../../support/db';
import { internalHeaders } from '../../support/env';
import { messagesFromTheBackend } from '../../support/fcm';
import { expect, test } from '../../support/fixtures';
import {
  announcementBody,
  type PublishedAnnouncement,
  PUBLISHER_ANNOUNCEMENTS,
  type PublisherAnnouncementView,
  randomLetters,
  type SignedIn,
} from '../../support/publishers';
import { addDays, dateInBrussels } from '../../support/time';

// The canary test of the deceased name (ADR 0003, pre-mortem 1; M2-23 spec, section 4), on the channels of sprint 3. One
// manifestly fictitious name per run, "Fictif Zorbec" and 6 random letters, goes through every door of the name, then the
// test looks for it everywhere it must never be, and fails at the first place it finds it:
// - A is published misspelled ("Zorbek"), corrected, postponed by a day, then the clock passes the day after its prayer;
// - B is published, then masked by a NAME_WITHOUT_CONSENT report;
// - C is published, reported for withdrawal with a comment that holds the name, then withdrawn through its secret link;
// - D is published and left to expire.
// The name is written to test-results/canary-name.txt, so that the log check of the e2e workflow can look for it in the
// logs of every container (.github/workflows/e2e.yml: "Zorbec" is one of its patterns). New channels join the canary as
// they arrive (M2-29 page and .ics, M2-32 FCM with content, M2-33 e-mails, M2-38 Sentry).

test.beforeEach(async ({ request }) => {
  await resetClock(request);
});

test.afterAll(async () => {
  await resetBackendClock();
});

interface Canary {
  /** The name as corrected and shown: "Fictif Zorbec xxxxxx". */
  name: string;
  /** The name as first published for A: "Fictif Zorbek xxxxxx". */
  misspelled: string;
}

/** The body of an answer, as text: what the canary searches. */
async function bodyOf(response: APIResponse): Promise<string> {
  return response.text();
}

/** The bodies of every page of a list route with an opaque cursor (publisher, admin), 100 items a page. */
async function everyPage(
  request: APIRequestContext,
  route: string,
  user: SignedIn,
  params: Record<string, string> = {},
): Promise<string[]> {
  const pages = await getAllPages(request, route, { ...params, limit: 100 }, { headers: user.headers, maxPages: 20 });
  return pages.map((page) => JSON.stringify(page));
}

/** Fails if `text` holds the canary in either spelling. */
function expectNoCanary(text: string, canary: Canary, where: string): void {
  expect(text, where).not.toContain(canary.name);
  expect(text, where).not.toContain(canary.misspelled);
}

/** Every search of the public feed, every page: never the name, a short id, nor the UUID of A to D (P1). */
async function expectFeedClean(
  request: APIRequestContext,
  sandbox: Sandbox,
  mosqueId: string,
  canary: Canary,
  published: PublishedAnnouncement[],
): Promise<void> {
  for (const search of feedSearches(sandbox, mosqueId)) {
    const trace = await readFeed(request, search);
    expectNoTrace(trace, {
      texts: [canary.name, canary.misspelled, ...published.map((one) => one.announcement.shortId)],
      uuids: published.map((one) => one.announcement.id),
    });
  }
}

/** How many rows of `table` hold `needle` anywhere, the whole row read as JSON text. */
async function rowsHolding(db: Pool, table: 'audit_log' | 'internal_notification', needle: string): Promise<number> {
  const { rows } = await db.query<{ count: number }>(
    `select count(*)::int as count from ${table} t where strpos(row_to_json(t)::text, $1) > 0`,
    [needle],
  );
  return rows[0]?.count ?? 0;
}

test.describe('Canary of the deceased name (ADR 0003, pre-mortem 1; M2-23, section 4)', () => {
  test('N5 C5 C6 P1 the canary name passes the doors of the name only while it may, and is found nowhere else', async ({
    request,
    portal,
    directory,
    db,
  }, testInfo) => {
    const suffix = randomLetters(6);
    const canary: Canary = { name: `Fictif Zorbec ${suffix}`, misspelled: `Fictif Zorbek ${suffix}` };
    mkdirSync(testInfo.project.outputDir, { recursive: true });
    writeFileSync(path.join(testInfo.project.outputDir, 'canary-name.txt'), `${canary.name}\n`);

    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const admin = await portal.admin();
    const tomorrow = addDays(dateInBrussels(drivenNow()), 1);
    const publish = (prayer: string, deceasedName: string) =>
      portal.publish(
        publisher,
        announcementBody(mosque.id, { ...CONSENT, deceasedName, prayerDate: tomorrow, prayer }),
      );
    const patchA = async (data: object): Promise<PublisherAnnouncementView> => {
      const response = await request.patch(`${PUBLISHER_ANNOUNCEMENTS}/${a.announcement.id}`, {
        headers: publisher.headers,
        data,
      });
      expect(response.status(), await response.text()).toBe(200);
      return (await response.json()) as PublisherAnnouncementView;
    };

    // A: misspelled, corrected, postponed by a day.
    const a = await publish('DHUHR', canary.misspelled);
    const corrected = await patchA({ deceasedName: canary.name });
    expect(corrected).toMatchObject({ deceasedName: canary.name, reviewedAt: null });
    expect(corrected.correctedAt).not.toBeNull();
    const aFinal = await patchA({ prayerDate: addDays(tomorrow, 1) });
    expect(aFinal.prayerDate).toBe(addDays(tomorrow, 1));
    // B: masked by a report.
    const b = await publish('ASR', canary.name);
    await reportAnnouncement(request, b.announcement.shortId, 'NAME_WITHOUT_CONSENT');
    // C: a withdrawal request whose comment holds the name, then the withdrawal through the secret link.
    const c = await publish('MAGHRIB', canary.name);
    await reportAnnouncement(
      request,
      c.announcement.shortId,
      'WITHDRAWAL_REQUEST',
      `${canary.name} : la famille demande le retrait (${E2E_COMMENT_MARKER}${suffix})`,
    );
    const withdrawal = await request.post(INTERNAL_WITHDRAWALS, {
      headers: internalHeaders(),
      data: { token: withdrawalToken(c) },
    });
    expect(withdrawal.status(), await withdrawal.text()).toBe(204);
    // D: left to expire.
    const d = await publish('ISHA', canary.name);
    const all = [a, b, c, d];

    await test.step('the public feed, after the publications: never the name, a short id or a UUID', async () => {
      await expectFeedClean(request, directory.sandbox, mosque.id, canary, all);
    });

    await test.step('before the end of the names: the name of A and D on their doors, never B after the masking nor C after the withdrawal', async () => {
      for (const [one, expected] of [
        [a, canary.name],
        [b, null],
        [d, canary.name],
      ] as const) {
        const page = await internalPage(request, idsOf(one).shortId);
        expect(page.status(), await page.text()).toBe(200);
        expect(((await page.json()) as { deceasedName: string | null }).deceasedName).toBe(expected);
        for (const [route, user] of [
          [PUBLISHER_ANNOUNCEMENTS, publisher],
          [ADMIN_ANNOUNCEMENTS, admin],
        ] as const) {
          const view = await request.get(`${route}/${idsOf(one).id}`, { headers: user.headers });
          const text = await bodyOf(view);
          expect(view.status(), text).toBe(200);
          expect(((await view.json()) as { deceasedName: string | null }).deceasedName).toBe(expected);
          expect(text, 'the misspelling is gone after the correction').not.toContain(canary.misspelled);
        }
      }
      const gone = await internalPage(request, idsOf(c).shortId);
      expect(gone.status()).toBe(410);
      expectNoCanary(await bodyOf(gone), canary, 'the page of C');
      for (const [route, user] of [
        [PUBLISHER_ANNOUNCEMENTS, publisher],
        [ADMIN_ANNOUNCEMENTS, admin],
      ] as const) {
        const view = await request.get(`${route}/${idsOf(c).id}`, { headers: user.headers });
        expect(view.status()).toBe(200);
        expectNoCanary(await bodyOf(view), canary, `${route} of C`);
      }
      for (const [route, user] of [
        [PUBLISHER_NOTIFICATIONS, publisher],
        [ADMIN_NOTIFICATIONS, admin],
        [ADMIN_REPORTS, admin],
      ] as const) {
        for (const text of await everyPage(request, route, user)) expectNoCanary(text, canary, route);
      }
    });

    await test.step('report.comment: no row holds "Zorbec" once C is withdrawn (S1)', async () => {
      const { rows } = await db.query<{ count: number }>(
        "select count(*)::int as count from report where comment like '%Zorbec%' or comment like '%Zorbek%'",
      );
      expect(rows[0]?.count).toBe(0);
    });

    await test.step('after the end of the names of A and D, no answer holds the name, on any door', async () => {
      const ends = [aFinal.nameVisibleUntil, d.announcement.nameVisibleUntil].sort();
      await moveClockPast(request, ends.at(-1) ?? '');
      await signInAgain(publisher, admin);
      await expectNoCanaryAnywhere();
      await expectFeedClean(request, directory.sandbox, mosque.id, canary, all);
    });

    await test.step('after the end of D, its page is gone, and the name is still nowhere', async () => {
      await moveClockPast(request, d.announcement.expiresAt);
      await signInAgain(publisher, admin);
      const page = await internalPage(request, idsOf(d).shortId);
      expect(page.status()).toBe(404);
      await expectNoCanaryAnywhere();
      await expectFeedClean(request, directory.sandbox, mosque.id, canary, all);
    });

    await test.step('audit_log and internal_notification, whole tables read as text, never hold the name', async () => {
      for (const table of ['audit_log', 'internal_notification'] as const) {
        for (const needle of [canary.name, canary.misspelled])
          expect(await rowsHolding(db, table, needle), table).toBe(0);
      }
    });

    await test.step('the fake FCM received no message (C3-off)', async () => {
      expect(await messagesFromTheBackend(request)).toEqual([]);
    });

    /** Every door of the name, after its end: the pages, the private log, the admin views and lists, the inboxes. */
    async function expectNoCanaryAnywhere(): Promise<void> {
      for (const one of all) {
        expectNoCanary(await bodyOf(await internalPage(request, idsOf(one).shortId)), canary, 'a page');
        for (const [route, user] of [
          [PUBLISHER_ANNOUNCEMENTS, publisher],
          [ADMIN_ANNOUNCEMENTS, admin],
        ] as const) {
          const view = await request.get(`${route}/${idsOf(one).id}`, { headers: user.headers });
          expect(view.status()).toBe(200);
          expectNoCanary(await bodyOf(view), canary, route);
        }
      }
      for (const [route, user, params] of [
        [PUBLISHER_ANNOUNCEMENTS, publisher, {}],
        [ADMIN_ANNOUNCEMENTS, admin, { mosqueId: mosque.id }],
        [PUBLISHER_NOTIFICATIONS, publisher, {}],
        [ADMIN_NOTIFICATIONS, admin, {}],
        [ADMIN_REPORTS, admin, {}],
      ] as const) {
        for (const text of await everyPage(request, route, user, params)) expectNoCanary(text, canary, route);
      }
    }
  });
});

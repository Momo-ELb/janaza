import { randomBytes } from 'node:crypto';

import type { APIRequestContext } from '@playwright/test';
import type { Pool } from 'pg';

import {
  ADMIN_ANNOUNCEMENTS,
  CONSENT,
  expectNoTrace,
  expectPageGone,
  feedSearches,
  idsOf,
  INTERNAL_PREVIEW,
  INTERNAL_WITHDRAWALS,
  notificationRows,
  pageView,
  readFeed,
  reportAnnouncement,
  withdrawalToken,
} from '../../support/announcements';
import { expectProblem } from '../../support/api';
import { NO_STORE } from '../../support/auth';
import { DECEASED_NAME_MARKER } from '../../support/db';
import { internalHeaders } from '../../support/env';
import { expect, test } from '../../support/fixtures';
import {
  announcementBody,
  announcementCount,
  announcementRow,
  auditRows,
  CONSENT_TEXT_VERSION,
  fictitiousName,
  PUBLISHER_ANNOUNCEMENTS,
  publisherRow,
  type PublisherAnnouncementView,
  TEST_ANNOUNCEMENTS,
} from '../../support/publishers';

// The scenarios of the acceptance of the announcements that do not move the clock (M2-23 spec, section 3; C1, C2, C6,
// E1, N5, R18). The driven-clock scenarios are in tests/time/. Each scenario creates its mosque, publishers and
// announcements in its worker's sandbox, with manifestly fictitious names, and the fixtures delete them afterwards.

/** The 400 of a name added after the publication (R18; M2-18-M2-19 spec, section 3). */
const NAME_ADDED = 'a name cannot be added after publication';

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

async function namedRows(db: Pool, name: string): Promise<number> {
  const { rows } = await db.query<{ count: number }>(
    'select count(*)::int as count from announcement where deceased_display = $1',
    [name],
  );
  return rows[0]?.count ?? 0;
}

function patch(request: APIRequestContext, headers: Record<string, string>, id: string, data: object) {
  return request.patch(`${PUBLISHER_ANNOUNCEMENTS}/${id}`, { headers, data });
}

/** A well-formed withdrawal token that no announcement holds: 16 random bytes in base64url. */
function unknownWithdrawalToken(): string {
  return randomBytes(16).toString('base64url');
}

test.describe('Acceptance of the announcements without the driven clock (M2-23, section 3)', () => {
  test('C2-anon publishes without consentName: no name stored, the page shows the formula of gender only', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });

    const published = await portal.publish(publisher, announcementBody(mosque.id, { gender: 'FEMALE' }));

    const { id, shortId } = idsOf(published);
    expect(published.announcement).toMatchObject({ consentName: false, deceasedName: null, gender: 'FEMALE' });
    expect(await announcementRow(db, id)).toMatchObject({
      deceased_display: null,
      consent_name: false,
      consent_text_version: null,
    });
    const page = await pageView(request, shortId);
    expect(page.deceasedName).toBeNull();
    expect(page.gender).toBe('FEMALE');
  });

  test('C2-refus refuses a name without the consent box: 400 on deceasedName, the value never quoted, no row', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const deceasedName = fictitiousName();

    const response = await request.post(PUBLISHER_ANNOUNCEMENTS, {
      headers: publisher.headers,
      data: announcementBody(mosque.id, { deceasedName }),
    });

    const problem = await expectProblem(response, {
      status: 400,
      type: '/problems/invalid-parameter',
      title: 'Invalid parameter',
    });
    expect(problem.errors).toEqual([{ parameter: 'deceasedName', message: 'requires consentName' }]);
    const text = await response.text();
    expect(text, 'the name is not quoted').not.toContain(deceasedName);
    expect(text, 'no part of the name is quoted').not.toContain(DECEASED_NAME_MARKER.trim());
    expect(await announcementCount(db, mosque.id)).toBe(0);
    expect(await namedRows(db, deceasedName)).toBe(0);
  });

  test('C1-nom publishes a consented name (text 2026-10-28): on the page, never in the public feed, audited without its value', async ({
    request,
    portal,
    directory,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const deceasedName = fictitiousName();

    const published = await portal.publish(publisher, announcementBody(mosque.id, { ...CONSENT, deceasedName }));

    const { id, shortId } = idsOf(published);
    expect(CONSENT_TEXT_VERSION).toBe('2026-10-28');
    expect(await announcementRow(db, id)).toMatchObject({
      deceased_display: deceasedName,
      consent_name: true,
      consent_text_version: '2026-10-28',
    });

    await test.step('the page shows the name', async () => {
      expect((await pageView(request, shortId)).deceasedName).toBe(deceasedName);
    });

    await test.step('the public feed lists the announcement, without its name, short id or UUID', async () => {
      for (const params of feedSearches(directory.sandbox, mosque.id)) {
        const trace = await readFeed(request, params);

        expect(trace.items).toEqual([
          expect.objectContaining({ prayerDate: published.announcement.prayerDate, prayer: 'DHUHR', gender: 'MALE' }),
        ]);
        expectNoTrace(trace, { texts: [deceasedName, shortId, publisher.id], uuids: [id] });
      }
    });

    await test.step('audit_log names deceased_display among the fields, never the value', async () => {
      const [audit, ...others] = await auditRows(db, id);
      expect(others).toEqual([]);
      expect(audit).toMatchObject({
        action: 'ANNOUNCEMENT_PUBLISHED',
        actor_kind: 'PUBLISHER',
        actor_id: publisher.id,
      });
      expect(audit?.changed_fields).toEqual(
        expect.arrayContaining(['deceased_display', 'consent_name', 'consent_text_version']),
      );
      expect(audit?.text).not.toContain(deceasedName);
    });
  });

  test('R18 refuses to add a name to an anonymous announcement after its publication, without quoting it', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const { id } = idsOf(await portal.publish(publisher, announcementBody(mosque.id)));
    const deceasedName = fictitiousName();

    const response = await patch(request, publisher.headers, id, { deceasedName });

    const problem = await expectProblem(response, {
      status: 400,
      type: '/problems/invalid-parameter',
      title: 'Invalid parameter',
    });
    expect(problem.errors).toEqual([{ parameter: 'deceasedName', message: NAME_ADDED }]);
    expect(response.headers()).toMatchObject(NO_STORE);
    expect(await response.text()).not.toContain(deceasedName);
    expect(await announcementRow(db, id)).toMatchObject({ deceased_display: null, consent_name: false });
    expect((await auditRows(db, id)).map((row) => row.action)).toEqual(['ANNOUNCEMENT_PUBLISHED']);

    await test.step('nor the consent box: consentName is unknown to the PATCH', async () => {
      const consent = await patch(request, publisher.headers, id, { consentName: true });

      const refused = await expectProblem(consent, {
        status: 400,
        type: '/problems/invalid-parameter',
        title: 'Invalid parameter',
      });
      expect(refused.errors?.map((error) => error.parameter)).toEqual(['consentName']);
      expect((await announcementRow(db, id)).consent_name).toBe(false);
    });
  });

  test('E1-essai the test mode of an unconfirmed publisher answers 200 and writes no announcement; publishing waits (403)', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque);
    const deceasedName = fictitiousName();
    const body = announcementBody(mosque.id, { ...CONSENT, deceasedName });
    expect(await announcementCount(db, mosque.id)).toBe(0);

    const response = await request.post(TEST_ANNOUNCEMENTS, { headers: publisher.headers, data: body });

    expect(response.status(), await response.text()).toBe(200);
    expect((await publisherRow(db, publisher.id)).test_announcement_at).not.toBeNull();
    expect(await announcementCount(db, mosque.id), 'no announcement row').toBe(0);
    expect(await namedRows(db, deceasedName), 'the name is stored nowhere').toBe(0);

    await test.step('a real publication is refused until the team confirms the publisher', async () => {
      const real = await request.post(PUBLISHER_ANNOUNCEMENTS, { headers: publisher.headers, data: body });

      await expectProblem(real, {
        status: 403,
        type: '/problems/publisher-not-confirmed',
        title: 'Publisher not confirmed',
      });
      expect(await announcementCount(db, mosque.id)).toBe(0);
    });
  });

  test('C6-masquage a NAME_WITHOUT_CONSENT report by short id masks the name at once, for good, and tells the team and the organization', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const deceasedName = fictitiousName();
    const { id, shortId } = idsOf(
      await portal.publish(publisher, announcementBody(mosque.id, { ...CONSENT, deceasedName })),
    );
    expect((await pageView(request, shortId)).deceasedName).toBe(deceasedName);

    const reportId = await reportAnnouncement(request, shortId, 'NAME_WITHOUT_CONSENT');

    await test.step('the page no longer shows the name, and the consent is withdrawn', async () => {
      expect((await pageView(request, shortId)).deceasedName).toBeNull();
      expect(await announcementRow(db, id)).toMatchObject({
        deceased_display: null,
        consent_name: false,
        consent_text_version: CONSENT_TEXT_VERSION,
        status: 'PUBLISHED',
      });
      const view = await request.get(`${PUBLISHER_ANNOUNCEMENTS}/${id}`, { headers: publisher.headers });
      expect(view.status(), await view.text()).toBe(200);
      expect((await view.json()) as PublisherAnnouncementView).toMatchObject({
        consentName: false,
        deceasedName: null,
      });
    });

    await test.step('two NAME_MASKED notifications, to the team and to the organization, identifiers only', async () => {
      const notifications = await notificationRows(db, id);
      expect(
        notifications.map(({ audience, organization_id, kind, report_id }) => ({
          audience,
          organization_id,
          kind,
          report_id,
        })),
      ).toEqual([
        { audience: 'TEAM', organization_id: null, kind: 'NAME_MASKED', report_id: reportId },
        { audience: 'ORGANIZATION', organization_id: mosque.id, kind: 'NAME_MASKED', report_id: reportId },
      ]);
      for (const { text } of notifications) expect(text).not.toContain(deceasedName);
    });

    await test.step('audit_log: anonymised by the public report, the fields without the value', async () => {
      const anonymised = (await auditRows(db, id)).filter((row) => row.action === 'ANNOUNCEMENT_ANONYMISED');
      expect(anonymised).toEqual([
        expect.objectContaining({ actor_kind: 'PUBLIC_REPORT', actor_id: reportId, target_kind: 'ANNOUNCEMENT' }),
      ]);
      expect(anonymised[0]?.changed_fields).toEqual(expect.arrayContaining(['deceased_display', 'consent_name']));
      expect(anonymised[0]?.text).not.toContain(deceasedName);
    });

    await test.step('the name cannot come back: a second PATCH of the name is refused', async () => {
      const response = await patch(request, publisher.headers, id, { deceasedName });

      const problem = await expectProblem(response, {
        status: 400,
        type: '/problems/invalid-parameter',
        title: 'Invalid parameter',
      });
      expect(problem.errors).toEqual([{ parameter: 'deceasedName', message: NAME_ADDED }]);
      expect(await response.text()).not.toContain(deceasedName);
      expect((await announcementRow(db, id)).deceased_display).toBeNull();
    });
  });

  test('C6-proche the preview of the link changes nothing, then the relative withdraws: 204, page 410, row purged, link dead', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const deceasedName = fictitiousName();
    const published = await portal.publish(
      publisher,
      announcementBody(mosque.id, { ...CONSENT, deceasedName, estimatedTime: '13:30' }),
    );
    const { id, shortId } = idsOf(published);
    const token = withdrawalToken(published);

    await test.step('the preview shows the mosque and the prayer, never the name or the gender, and writes nothing', async () => {
      const before = { row: (await announcementRow(db, id)).text, audit: await auditRows(db, id) };

      const response = await request.post(INTERNAL_PREVIEW, { headers: internalHeaders(), data: { token } });

      expect(response.status(), await response.text()).toBe(200);
      expect(response.headers()['cache-control']).toBe(NO_STORE['cache-control']);
      expect(await response.json()).toEqual({
        mosque: { name: mosque.name, address: published.announcement.mosque.address },
        prayerDate: published.announcement.prayerDate,
        prayer: 'DHUHR',
        estimatedTime: '13:30',
      });
      const text = await response.text();
      for (const value of [deceasedName, id, shortId]) expect(text).not.toContain(value);
      expect((await announcementRow(db, id)).text, 'the row is unchanged').toBe(before.row);
      expect(await auditRows(db, id), 'no audit row').toEqual(before.audit);
    });

    await test.step('the withdrawal answers 204 and purges the row at once', async () => {
      const response = await request.post(INTERNAL_WITHDRAWALS, { headers: internalHeaders(), data: { token } });

      expect(response.status(), await response.text()).toBe(204);
      const row = await announcementRow(db, id);
      expect(row).toMatchObject({ status: 'WITHDRAWN', withdrawn_by: 'RELATIVE' });
      expect(row.purged_at).not.toBeNull();
      for (const column of PURGED_COLUMNS) expect(row[column], column).toBeNull();
      expect(row.text).not.toContain(deceasedName);
      await expectPageGone(request, shortId);
      expect((await auditRows(db, id)).at(-1)).toMatchObject({
        action: 'ANNOUNCEMENT_WITHDRAWN',
        actor_kind: 'RELATIVE_LINK',
        actor_id: null,
      });
    });

    await test.step('the team and the organization are told, identifiers only', async () => {
      const notifications = await notificationRows(db, id);
      expect(
        notifications.map(({ audience, organization_id, kind, report_id }) => ({
          audience,
          organization_id,
          kind,
          report_id,
        })),
      ).toEqual([
        { audience: 'TEAM', organization_id: null, kind: 'ANNOUNCEMENT_WITHDRAWN', report_id: null },
        { audience: 'ORGANIZATION', organization_id: mosque.id, kind: 'ANNOUNCEMENT_WITHDRAWN', report_id: null },
      ]);
    });

    await test.step('the link replayed answers the 404 of an unknown token, preview and withdrawal alike', async () => {
      for (const path of [INTERNAL_PREVIEW, INTERNAL_WITHDRAWALS]) {
        const replayed = await request.post(path, { headers: internalHeaders(), data: { token } });
        const unknown = await request.post(path, {
          headers: internalHeaders(),
          data: { token: unknownWithdrawalToken() },
        });

        expect(replayed.status(), await replayed.text()).toBe(404);
        expect(await replayed.json()).toEqual(await unknown.json());
      }
    });
  });

  test('C6-équipe the team withdraws one announcement and anonymises another: purged, withdrawn by TEAM, the publishing organization told', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const funeralHome = await portal.funeralHome();
    const publisher = await portal.seedPublisher({ id: funeralHome.id, type: 'FUNERAL_HOME' }, { trusted: true });
    const admin = await portal.admin();
    const names = [fictitiousName(), fictitiousName()];
    const publish = async (deceasedName: string) =>
      idsOf(await portal.publish(publisher, announcementBody(mosque.id, { ...CONSENT, deceasedName }, funeralHome.id)));
    const withdrawn = await publish(names[0] ?? '');
    const anonymised = await publish(names[1] ?? '');

    await test.step('withdrawal by the team: purged at once, withdrawn by TEAM', async () => {
      const response = await request.post(`${ADMIN_ANNOUNCEMENTS}/${withdrawn.id}/withdrawal`, {
        headers: admin.headers,
      });

      expect(response.status(), await response.text()).toBe(200);
      expect(await response.json()).toMatchObject({ status: 'WITHDRAWN', withdrawnBy: 'TEAM', deceasedName: null });
      const row = await announcementRow(db, withdrawn.id);
      expect(row).toMatchObject({ status: 'WITHDRAWN', withdrawn_by: 'TEAM' });
      expect(row.purged_at).not.toBeNull();
      for (const column of PURGED_COLUMNS) expect(row[column], column).toBeNull();
      await expectPageGone(request, withdrawn.shortId);
      expect((await auditRows(db, withdrawn.id)).at(-1)).toMatchObject({
        action: 'ANNOUNCEMENT_WITHDRAWN',
        actor_kind: 'ACCOUNT',
      });
    });

    await test.step('anonymisation by the team: the name and the consent gone, the announcement still published', async () => {
      const response = await request.post(`${ADMIN_ANNOUNCEMENTS}/${anonymised.id}/anonymisation`, {
        headers: admin.headers,
      });

      expect(response.status(), await response.text()).toBe(200);
      expect(await response.json()).toMatchObject({ status: 'PUBLISHED', consentName: false, deceasedName: null });
      expect(await announcementRow(db, anonymised.id)).toMatchObject({
        status: 'PUBLISHED',
        deceased_display: null,
        consent_name: false,
        purged_at: null,
      });
      expect((await pageView(request, anonymised.shortId)).deceasedName).toBeNull();
    });

    await test.step('the publishing organization, not the mosque of the prayer, is told; the team is not (P6)', async () => {
      for (const [{ id }, kind] of [
        [withdrawn, 'ANNOUNCEMENT_WITHDRAWN'],
        [anonymised, 'ANNOUNCEMENT_ANONYMISED'],
      ] as const) {
        const notifications = await notificationRows(db, id);
        expect(
          notifications.map(({ audience, organization_id, kind: written }) => ({
            audience,
            organization_id,
            kind: written,
          })),
        ).toEqual([{ audience: 'ORGANIZATION', organization_id: funeralHome.id, kind }]);
      }
    });

    await test.step('the public feed lists the anonymised announcement only, by either organization, without a name', async () => {
      for (const organizationId of [funeralHome.id, mosque.id]) {
        const trace = await readFeed(request, { organizationId });

        expect(trace.items).toHaveLength(1);
        expectNoTrace(trace, {
          texts: [...names, withdrawn.shortId, anonymised.shortId],
          uuids: [withdrawn.id, anonymised.id],
        });
      }
    });
  });
});

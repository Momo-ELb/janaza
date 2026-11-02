import { randomUUID } from 'node:crypto';

import type { APIResponse } from '@playwright/test';
import type { Pool } from 'pg';

import { expectProblem, type Problem, UUID_V7 } from '../../support/api';
import { NO_STORE } from '../../support/auth';
import { DECEASED_NAME_MARKER } from '../../support/db';
import { messagesFromTheBackend } from '../../support/fcm';
import { expect, skipNearBrusselsMidnight, test } from '../../support/fixtures';
import {
  announcementBody,
  announcementCount,
  announcementRow,
  auditRows,
  brusselsMidnight,
  CONSENT_TEXT_VERSION,
  fictitiousName,
  fridayOnOrAfter,
  PUBLIC_BASE_URL,
  PUBLISHER_ANNOUNCEMENTS,
  type PublishedAnnouncement,
  publisherRow,
  sha256Hex,
  TEST_ANNOUNCEMENTS,
  type TestAnnouncement,
} from '../../support/publishers';
import { addDays, ISO_UTC_INSTANT, storedMicros, todayInBrussels } from '../../support/time';

// Publication of an announcement and its test mode (M2-16 and M2-17 specs; C1, C2, C4, E1, N5; ADR 0003, points 4 and
// 5; ADR 0004, point 1). The publishers are linked and confirmed in SQL, as the team would after the verification call
// (support/publishers.ts, seedPublisher); the whole confirmation through the API is in admin-publishers.spec.ts. Every
// deceased name starts with "Fictif" (infra/ci/check-fictitious-names.sh), but the one that checks the guard of the
// non-production environments, which still holds the marker so that the log check of the e2e workflow would see it.

const CONSENT = { consentName: true, consentTextVersion: CONSENT_TEXT_VERSION };
const SHORT_ID = /^[0-9A-Za-z]{10}$/;
const WITHDRAWAL_URL = new RegExp(`^${PUBLIC_BASE_URL}/retrait/([A-Za-z0-9_-]{22})$`);
const NAME_FORMAT = 'must be 2 to 80 letters, spaces, apostrophes, hyphens or periods, starting with a letter';
const WITHIN_10_DAYS = 'must be within the next 10 days';
/** The address of every organization of the tests' directory (support/directory.ts). */
const E2E_ADDRESS = 'Rue Fictive 1, 6700 Arlon';

/** "Exemple Fictif": manifestly fictitious, and refused by the guard outside production, which wants "Fictif" first. */
const markerLast = (): string => ['Exemple', DECEASED_NAME_MARKER.trim()].join(' ');

/** The token of the family's withdrawal link in `withdrawalUrl`. */
function withdrawalToken(published: PublishedAnnouncement): string {
  const token = WITHDRAWAL_URL.exec(published.withdrawalUrl)?.[1];
  expect(token, `withdrawalUrl ${published.withdrawalUrl}`).toBeDefined();
  return token ?? '';
}

interface ParameterError {
  parameter: string;
  message: string;
}

const byParameter = (errors: ParameterError[]) => [...errors].sort((a, b) => a.parameter.localeCompare(b.parameter));

/**
 * A 400 on exactly these errors, in this order, whose text quotes none of `sent`, and nothing written for the mosque.
 * The first `unknownProperties` errors, those of the unknown properties, come in any order: Jackson collects them in
 * an order of its own.
 */
async function expectRefused(
  response: APIResponse,
  errors: ParameterError[],
  {
    db,
    mosqueId,
    sent = [],
    unknownProperties = 0,
  }: { db: Pool; mosqueId: string; sent?: unknown[]; unknownProperties?: number },
): Promise<Problem> {
  const problem = await expectProblem(response, {
    status: 400,
    type: '/problems/invalid-parameter',
    title: 'Invalid parameter',
  });
  const received = problem.errors ?? [];
  expect(byParameter(received.slice(0, unknownProperties))).toEqual(byParameter(errors.slice(0, unknownProperties)));
  expect(received.slice(unknownProperties)).toEqual(errors.slice(unknownProperties));
  expect(problem.detail, 'the errors, in their order').toBe(
    received.map(({ parameter, message }) => `${parameter}: ${message}`).join('; '),
  );
  expect(response.headers()).toMatchObject(NO_STORE);
  const text = await response.text();
  for (const value of sent) expect(text, 'no value received is quoted').not.toContain(String(value));
  expect(await announcementCount(db, mosqueId), 'nothing written').toBe(0);
  return problem;
}

/** `date`, or the next day when `date` is a Friday. */
function notAFridayFrom(date: string): string {
  return fridayOnOrAfter(date) === date ? addDays(date, 1) : date;
}

async function announcementsNamed(db: Pool, name: string): Promise<number> {
  const { rows } = await db.query<{ count: number }>(
    'select count(*)::int as count from announcement where deceased_display = $1',
    [name],
  );
  return rows[0]?.count ?? 0;
}

test.describe('POST /api/v1/publisher/announcements (M2-17; C1, C2, E1, N5)', () => {
  test('C2 publishes anonymously by default: no name, no consent, the withdrawal link once, never cached', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const body = announcementBody(mosque.id);
    const prayerDate = String(body.prayerDate);

    const response = await request.post(PUBLISHER_ANNOUNCEMENTS, { headers: publisher.headers, data: body });

    expect(response.status(), await response.text()).toBe(201);
    expect(response.headers()).toMatchObject(NO_STORE);
    const published = (await response.json()) as PublishedAnnouncement;
    const { announcement } = published;
    expect(published).toEqual({
      announcement: {
        id: expect.stringMatching(UUID_V7),
        shortId: expect.stringMatching(SHORT_ID),
        status: 'PUBLISHED',
        organization: { id: mosque.id, type: 'MOSQUE', name: mosque.name },
        mosque: { id: mosque.id, name: mosque.name, address: E2E_ADDRESS },
        prayerDate,
        prayer: 'DHUHR',
        estimatedTime: null,
        gender: 'MALE',
        burial: { kind: 'UNKNOWN', cemetery: null, country: null },
        ceremonyLanguage: null,
        consentName: false,
        deceasedName: null,
        nameVisibleUntil: brusselsMidnight(addDays(prayerDate, 2)),
        expiresAt: brusselsMidnight(addDays(prayerDate, 7)),
        createdAt: expect.stringMatching(ISO_UTC_INSTANT),
        publishedAt: announcement.createdAt,
        correctedAt: null,
        reviewedAt: null,
        withdrawnAt: null,
        withdrawnBy: null,
      },
      publicUrl: `${PUBLIC_BASE_URL}/${announcement.shortId}`,
      withdrawalUrl: expect.stringMatching(WITHDRAWAL_URL),
    });
    expect(response.headers().location).toBe(`${PUBLISHER_ANNOUNCEMENTS}/${announcement.id}`);

    await test.step('the row: anonymous, its deadlines generated, only the hash of the withdrawal token', async () => {
      const token = withdrawalToken(published);
      const row = await announcementRow(db, announcement.id);

      expect(row).toMatchObject({
        short_id: announcement.shortId,
        status: 'PUBLISHED',
        organization_id: mosque.id,
        organization_type: 'MOSQUE',
        publisher_id: publisher.id,
        mosque_id: mosque.id,
        consent_name: false,
        consent_text_version: null,
        deceased_display: null,
        purged_at: null,
        withdrawal_token_hash: sha256Hex(token),
      });
      expect((row.name_expires_at as Date).getTime()).toBe(Date.parse(announcement.nameVisibleUntil));
      expect((row.expires_at as Date).getTime()).toBe(Date.parse(announcement.expiresAt));
      expect(row.text, 'the token itself is never stored').not.toContain(token);
    });

    await test.step('audit_log: published by the publisher, neither name nor consent in the fields', async () => {
      const rows = await auditRows(db, announcement.id);

      expect(
        rows.map(({ action, actor_kind, actor_id, target_kind }) => ({ action, actor_kind, actor_id, target_kind })),
      ).toEqual([
        {
          action: 'ANNOUNCEMENT_PUBLISHED',
          actor_kind: 'PUBLISHER',
          actor_id: publisher.id,
          target_kind: 'ANNOUNCEMENT',
        },
      ]);
      expect(rows[0]?.changed_fields).not.toEqual(
        expect.arrayContaining([expect.stringMatching(/^(deceased_display|consent_name|consent_text_version)$/)]),
      );
      expect(rows[0]?.text).not.toContain(withdrawalToken(published));
    });
  });

  test('C1 publishes a consented name with the version of the consent text, its author and time in audit_log', async ({
    request,
    portal,
    directory,
    db,
  }) => {
    const mosque = await portal.mosque();
    const cemetery = await directory.cemetery({ label: 'Cimetière Fictif des annonces' });
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const deceasedName = fictitiousName();
    const body = announcementBody(mosque.id, {
      ...CONSENT,
      deceasedName,
      prayer: 'ASR',
      estimatedTime: '16:45',
      gender: 'FEMALE',
      burial: { kind: 'CEMETERY', cemeteryKey: cemetery.key },
      ceremonyLanguage: 'ar',
    });

    const response = await request.post(PUBLISHER_ANNOUNCEMENTS, { headers: publisher.headers, data: body });

    expect(response.status(), await response.text()).toBe(201);
    const { announcement } = (await response.json()) as PublishedAnnouncement;
    expect(announcement).toMatchObject({
      status: 'PUBLISHED',
      prayer: 'ASR',
      estimatedTime: '16:45',
      gender: 'FEMALE',
      burial: { kind: 'CEMETERY', cemetery: { key: cemetery.key, name: cemetery.name }, country: null },
      ceremonyLanguage: 'ar',
      consentName: true,
      deceasedName,
    });
    const row = await announcementRow(db, announcement.id);
    expect(row).toMatchObject({
      deceased_display: deceasedName,
      consent_name: true,
      consent_text_version: CONSENT_TEXT_VERSION,
      burial_kind: 'CEMETERY',
      burial_cemetery_key: cemetery.key,
      ceremony_language: 'ar',
    });
    const [audit, ...others] = await auditRows(db, announcement.id);
    expect(others).toEqual([]);
    expect(audit).toMatchObject({ action: 'ANNOUNCEMENT_PUBLISHED', actor_kind: 'PUBLISHER', actor_id: publisher.id });
    expect(audit?.changed_fields, 'R18: who consented, and when, by the fields of the publication').toEqual(
      expect.arrayContaining([
        'consent_name',
        'consent_text_version',
        'deceased_display',
        'burial_cemetery_key',
        'estimated_time',
        'ceremony_language',
      ]),
    );
    expect(audit?.text, 'the field names, never the name').not.toContain(deceasedName);
  });

  test('C1 stores a consented name normalized: composed accents, single spaces, no space around', async ({
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    // A decomposed é (e and U+0301), a no-break space and doubled spaces.
    const deceasedName = 'Fictif  Amélie  d’Exemple-Test ';
    const expectedDeceasedName = 'Fictif Amélie d’Exemple-Test';

    const { announcement } = await portal.publish(publisher, announcementBody(mosque.id, { ...CONSENT, deceasedName }));

    expect(announcement.deceasedName).toBe(expectedDeceasedName);
    expect((await announcementRow(db, announcement.id)).deceased_display).toBe(expectedDeceasedName);
  });

  test('C1 accepts the letters of other scripts in a consented name: the locale of the stack database sees them', async ({
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    // Isolated letters, as the probe of V10: alif, ba, ta with a fatha; İ, ö, ç. Not a name.
    const deceasedName = 'Fictif ابتَ İöç';

    const { announcement } = await portal.publish(publisher, announcementBody(mosque.id, { ...CONSENT, deceasedName }));

    expect(announcement.deceasedName).toBe(deceasedName);
    expect((await announcementRow(db, announcement.id)).deceased_display).toBe(deceasedName);
  });

  test('C2 refuses a name without the consent box instead of dropping it, and writes nothing', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const deceasedName = fictitiousName();
    const cases = [
      { name: 'a name without consentName', fields: { deceasedName } },
      { name: 'a name with consentName false', fields: { consentName: false, deceasedName } },
      {
        name: 'a name and the version of the consent text, without consentName',
        fields: { consentTextVersion: CONSENT_TEXT_VERSION, deceasedName },
        errors: [
          { parameter: 'consentTextVersion', message: 'must be absent without consentName' },
          { parameter: 'deceasedName', message: 'requires consentName' },
        ],
      },
    ];

    for (const { name, fields, errors } of cases) {
      await test.step(name, async () => {
        const response = await request.post(PUBLISHER_ANNOUNCEMENTS, {
          headers: publisher.headers,
          data: announcementBody(mosque.id, fields),
        });

        await expectRefused(response, errors ?? [{ parameter: 'deceasedName', message: 'requires consentName' }], {
          db,
          mosqueId: mosque.id,
          sent: [deceasedName, DECEASED_NAME_MARKER.trim()],
        });
      });
    }
    expect(await announcementsNamed(db, deceasedName)).toBe(0);
  });

  test('C2 refuses the consent box without a name, without the version of its text, or with an unknown version', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const deceasedName = fictitiousName();
    const cases = [
      {
        name: 'consent without a name',
        fields: { ...CONSENT },
        errors: [{ parameter: 'deceasedName', message: 'is required with consentName' }],
      },
      {
        name: 'consent without the version of its text',
        fields: { consentName: true, deceasedName },
        errors: [{ parameter: 'consentTextVersion', message: 'is required with consentName' }],
      },
      {
        name: 'consent with an unknown version of its text',
        fields: { ...CONSENT, consentTextVersion: '2025-01-01', deceasedName },
        errors: [{ parameter: 'consentTextVersion', message: 'unknown version' }],
      },
    ];

    for (const { name, fields, errors } of cases) {
      await test.step(name, async () => {
        const response = await request.post(PUBLISHER_ANNOUNCEMENTS, {
          headers: publisher.headers,
          data: announcementBody(mosque.id, fields),
        });

        await expectRefused(response, errors, { db, mosqueId: mosque.id, sent: [deceasedName, '2025-01-01'] });
      });
    }
  });

  test('C2 reads consentName as a JSON boolean only', async ({ request, portal, db }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const deceasedName = fictitiousName();

    const response = await request.post(PUBLISHER_ANNOUNCEMENTS, {
      headers: publisher.headers,
      data: announcementBody(mosque.id, { ...CONSENT, consentName: 'true', deceasedName }),
    });

    const problem = await expectProblem(response, {
      status: 400,
      type: '/problems/invalid-parameter',
      title: 'Invalid parameter',
    });
    expect(problem.errors?.map((error) => error.parameter)).toContain('consentName');
    expect(await response.text()).not.toContain(deceasedName);
    expect(await announcementCount(db, mosque.id)).toBe(0);
  });

  test('N5 refuses a name with a digit, a comma, an emoji, a direction mark or of 81 letters, without quoting it', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const names = [
      'Fictif Exemple 1950',
      'Fictif Exemple ١٩٥٠',
      'Fictif Exemple, cancer',
      'Fictif Exemple \u{1f339}',
      'Fictif ‏Exemple',
      `Fictif ${'x'.repeat(74)}`,
    ];

    for (const deceasedName of names) {
      await test.step(`${deceasedName.length} characters`, async () => {
        const response = await request.post(PUBLISHER_ANNOUNCEMENTS, {
          headers: publisher.headers,
          data: announcementBody(mosque.id, { ...CONSENT, deceasedName }),
        });

        await expectRefused(response, [{ parameter: 'deceasedName', message: NAME_FORMAT }], {
          db,
          mosqueId: mosque.id,
          sent: [deceasedName, DECEASED_NAME_MARKER.trim()],
        });
      });
    }
  });

  test('M2-16 refuses outside production a consented name that does not start with "Fictif"', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const deceasedName = markerLast();

    const response = await request.post(PUBLISHER_ANNOUNCEMENTS, {
      headers: publisher.headers,
      data: announcementBody(mosque.id, { ...CONSENT, deceasedName }),
    });

    await expectRefused(
      response,
      [{ parameter: 'deceasedName', message: 'outside production, a name must start with "Fictif"' }],
      { db, mosqueId: mosque.id, sent: [deceasedName] },
    );
    expect(await announcementsNamed(db, deceasedName)).toBe(0);
  });

  test('E1 refuses a real announcement of a publisher the team has not confirmed, whatever its body, and writes nothing', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publishers = [
      { name: 'before its test announcement', publisher: await portal.seedPublisher(mosque) },
      { name: 'after its test announcement', publisher: await portal.seedPublisher(mosque, { tested: true }) },
    ];

    for (const { name, publisher } of publishers) {
      await test.step(name, async () => {
        for (const body of [announcementBody(mosque.id), announcementBody(mosque.id, { gender: 'OTHER' })]) {
          const response = await request.post(PUBLISHER_ANNOUNCEMENTS, { headers: publisher.headers, data: body });

          const problem = await expectProblem(response, {
            status: 403,
            type: '/problems/publisher-not-confirmed',
            title: 'Publisher not confirmed',
          });
          expect(problem.detail).toBe('Make the test announcement with the team first');
          expect(response.headers()).toMatchObject(NO_STORE);
        }
      });
    }
    expect(await announcementCount(db, mosque.id)).toBe(0);
  });

  test('refuses an announcement for an organization the account does not publish for', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const other = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });

    const response = await request.post(PUBLISHER_ANNOUNCEMENTS, {
      headers: publisher.headers,
      data: announcementBody(other.id),
    });

    await expectRefused(response, [{ parameter: 'organizationId', message: 'not a publisher of this organization' }], {
      db,
      mosqueId: other.id,
    });
  });

  test('C1 publishes for a funeral home, at the mosque of the prayer, and for a repatriation', async ({ portal }) => {
    const mosque = await portal.mosque();
    const funeralHome = await portal.funeralHome();
    const publisher = await portal.seedPublisher({ id: funeralHome.id, type: 'FUNERAL_HOME' }, { trusted: true });

    const { announcement } = await portal.publish(
      publisher,
      announcementBody(mosque.id, { burial: { kind: 'REPATRIATION', country: 'MA' } }, funeralHome.id),
    );

    expect(announcement).toMatchObject({
      organization: { id: funeralHome.id, type: 'FUNERAL_HOME', name: funeralHome.name },
      mosque: { id: mosque.id, name: mosque.name, address: E2E_ADDRESS },
      burial: { kind: 'REPATRIATION', cemetery: null, country: 'MA' },
    });
  });

  test('C4 accepts a prayer date from today to 10 days later in Brussels, and refuses the days around', async ({
    request,
    portal,
    db,
  }) => {
    skipNearBrusselsMidnight();
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const today = todayInBrussels();

    for (const days of [0, 10]) {
      await test.step(`today + ${days}: published, its deadlines from the prayer date`, async () => {
        const prayerDate = addDays(today, days);

        const { announcement } = await portal.publish(publisher, announcementBody(mosque.id, { prayerDate }));

        expect(announcement).toMatchObject({
          prayerDate,
          nameVisibleUntil: brusselsMidnight(addDays(prayerDate, 2)),
          expiresAt: brusselsMidnight(addDays(prayerDate, 7)),
        });
        const row = await announcementRow(db, announcement.id);
        expect((row.expires_at as Date).getTime()).toBe(Date.parse(announcement.expiresAt));
      });
    }
    const other = await portal.mosque();
    const outside = await portal.seedPublisher(other, { trusted: true });
    const refused = [
      { prayerDate: addDays(today, -1), message: WITHIN_10_DAYS },
      { prayerDate: addDays(today, 11), message: WITHIN_10_DAYS },
      { prayerDate: `${today.slice(0, 8)}32`, message: 'must be a date, YYYY-MM-DD' },
      { prayerDate: today.split('-').reverse().join('/'), message: 'must be a date, YYYY-MM-DD' },
    ];
    for (const { prayerDate, message } of refused) {
      await test.step(`${prayerDate}: refused`, async () => {
        const response = await request.post(PUBLISHER_ANNOUNCEMENTS, {
          headers: outside.headers,
          data: announcementBody(other.id, { prayerDate }),
        });

        await expectRefused(response, [{ parameter: 'prayerDate', message }], { db, mosqueId: other.id });
      });
    }
  });

  test('accepts JUMUA on a Friday only, and only the prayers of the list', async ({ request, portal, db }) => {
    skipNearBrusselsMidnight();
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const friday = fridayOnOrAfter(todayInBrussels());
    const other = await portal.mosque();
    const refusing = await portal.seedPublisher(other, { trusted: true });

    const { announcement } = await portal.publish(
      publisher,
      announcementBody(mosque.id, { prayer: 'JUMUA', prayerDate: friday }),
    );
    expect(announcement).toMatchObject({ prayer: 'JUMUA', prayerDate: friday });

    for (const { body, errors } of [
      {
        body: { prayer: 'JUMUA', prayerDate: addDays(friday, 1) },
        errors: [{ parameter: 'prayer', message: 'JUMUA is only on Fridays' }],
      },
      {
        body: { prayer: 'TARAWIH' },
        errors: [{ parameter: 'prayer', message: 'must be one of FAJR, DHUHR, JUMUA, ASR, MAGHRIB, ISHA' }],
      },
    ]) {
      const response = await request.post(PUBLISHER_ANNOUNCEMENTS, {
        headers: refusing.headers,
        data: announcementBody(other.id, body),
      });

      await expectRefused(response, errors, { db, mosqueId: other.id, sent: ['TARAWIH'] });
    }
  });

  test('refuses a burial or a mosque the directory does not have, or of the wrong form', async ({
    request,
    portal,
    directory,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const planned = await directory.cemetery({ label: 'Cimetière Fictif Prévu', status: 'PLANNED' });
    const withdrawn = await directory.cemetery({ label: 'Cimetière Fictif Retiré', withdrawn: true });
    const withdrawnMosque = await portal.mosque('Mosquée Fictive Retirée', true);
    const funeralHome = await portal.funeralHome();
    const unknownMosque = randomUUID();
    const cases: { name: string; fields: Record<string, unknown>; errors: { parameter: string; message: string }[] }[] =
      [
        {
          name: 'a planned cemetery',
          fields: { burial: { kind: 'CEMETERY', cemeteryKey: planned.key } },
          errors: [{ parameter: 'burial.cemeteryKey', message: 'unknown cemetery' }],
        },
        {
          name: 'a withdrawn cemetery',
          fields: { burial: { kind: 'CEMETERY', cemeteryKey: withdrawn.key } },
          errors: [{ parameter: 'burial.cemeteryKey', message: 'unknown cemetery' }],
        },
        {
          name: 'a cemetery burial without its cemetery',
          fields: { burial: { kind: 'CEMETERY' } },
          errors: [{ parameter: 'burial.cemeteryKey', message: 'is required' }],
        },
        {
          name: 'a repatriation to an unknown country',
          fields: { burial: { kind: 'REPATRIATION', country: 'XX' } },
          errors: [{ parameter: 'burial.country', message: 'must be an ISO 3166-1 alpha-2 code' }],
        },
        {
          name: 'a cemetery with an unknown burial',
          fields: { burial: { kind: 'UNKNOWN', cemeteryKey: planned.key } },
          errors: [{ parameter: 'burial.cemeteryKey', message: 'must be absent unless kind is CEMETERY' }],
        },
        {
          name: 'an unknown property of the burial',
          fields: { burial: { kind: 'UNKNOWN', plot: 'Carré fictif' } },
          errors: [{ parameter: 'burial.plot', message: 'unknown property' }],
        },
        {
          name: 'an unknown mosque',
          fields: { mosqueId: unknownMosque },
          errors: [{ parameter: 'mosqueId', message: 'unknown mosque' }],
        },
        {
          name: 'a withdrawn mosque',
          fields: { mosqueId: withdrawnMosque.id },
          errors: [{ parameter: 'mosqueId', message: 'unknown mosque' }],
        },
        {
          name: 'a funeral home as the mosque',
          fields: { mosqueId: funeralHome.id },
          errors: [{ parameter: 'mosqueId', message: 'unknown mosque' }],
        },
      ];

    for (const { name, fields, errors } of cases) {
      await test.step(name, async () => {
        const response = await request.post(PUBLISHER_ANNOUNCEMENTS, {
          headers: publisher.headers,
          data: announcementBody(mosque.id, fields),
        });

        await expectRefused(response, errors, {
          db,
          mosqueId: mosque.id,
          sent: [planned.key, withdrawn.key, unknownMosque, 'Carré fictif'],
        });
      });
    }
  });

  test('groups every error of the body in one 400, in the order of the body, never quoting a value', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const deceasedName = fictitiousName();
    const unknownMosque = randomUUID();
    // Out of the window and not a Friday: both errors of the date and of JUMUA.
    const notFriday = notAFridayFrom(addDays(todayInBrussels(), 11));
    const body = {
      organizationId: mosque.id,
      cause: 'Fictif cause',
      'Fictif Inconnu': true,
      mosqueId: unknownMosque,
      prayerDate: notFriday,
      prayer: 'JUMUA',
      estimatedTime: '25:00',
      gender: 'OTHER',
      burial: { kind: 'BURIED' },
      ceremonyLanguage: 'arabic',
      consentTextVersion: CONSENT_TEXT_VERSION,
      deceasedName,
    };

    const response = await request.post(PUBLISHER_ANNOUNCEMENTS, { headers: publisher.headers, data: body });

    await expectRefused(
      response,
      [
        { parameter: 'cause', message: 'unknown property' },
        { parameter: 'body', message: 'unknown property' },
        { parameter: 'mosqueId', message: 'unknown mosque' },
        { parameter: 'prayerDate', message: WITHIN_10_DAYS },
        { parameter: 'prayer', message: 'JUMUA is only on Fridays' },
        { parameter: 'estimatedTime', message: 'must be HH:MM' },
        { parameter: 'gender', message: 'must be one of MALE, FEMALE' },
        { parameter: 'burial.kind', message: 'must be one of UNKNOWN, CEMETERY, REPATRIATION' },
        { parameter: 'ceremonyLanguage', message: 'must be an ISO 639-1 code in lower case' },
        { parameter: 'consentTextVersion', message: 'must be absent without consentName' },
        { parameter: 'deceasedName', message: 'requires consentName' },
      ],
      {
        db,
        mosqueId: mosque.id,
        sent: [DECEASED_NAME_MARKER.trim(), unknownMosque, notFriday, '25:00', 'OTHER', 'BURIED', 'arabic'],
        unknownProperties: 2,
      },
    );
  });
});

test.describe('POST /api/v1/publisher/announcements/test (M2-17, E1)', () => {
  test('E1 lets a publisher the team has not confirmed make its test announcement, which writes no announcement', async ({
    request,
    portal,
    directory,
    db,
  }) => {
    const mosque = await portal.mosque();
    const cemetery = await directory.cemetery({ label: 'Cimetière Fictif de l’essai' });
    const publisher = await portal.seedPublisher(mosque);
    const deceasedName = fictitiousName();
    const body = announcementBody(mosque.id, {
      ...CONSENT,
      deceasedName,
      estimatedTime: '14:05',
      gender: 'FEMALE',
      burial: { kind: 'CEMETERY', cemeteryKey: cemetery.key },
      ceremonyLanguage: 'fr',
    });
    const prayerDate = String(body.prayerDate);

    const response = await request.post(TEST_ANNOUNCEMENTS, { headers: publisher.headers, data: body });

    expect(response.status(), await response.text()).toBe(200);
    expect(response.headers()).toMatchObject(NO_STORE);
    const tested = (await response.json()) as TestAnnouncement;
    expect(tested).toEqual({
      testAnnouncementAt: expect.stringMatching(ISO_UTC_INSTANT),
      page: {
        deceasedName,
        gender: 'FEMALE',
        mosque: {
          id: mosque.id,
          name: mosque.name,
          address: E2E_ADDRESS,
          location: { lat: expect.any(Number), lon: expect.any(Number) },
        },
        prayerDate,
        prayer: 'DHUHR',
        estimatedTime: '14:05',
        burial: { kind: 'CEMETERY', cemetery: { key: cemetery.key, name: cemetery.name }, country: null },
        ceremonyLanguage: 'fr',
        nameVisibleUntil: brusselsMidnight(addDays(prayerDate, 2)),
        expiresAt: brusselsMidnight(addDays(prayerDate, 7)),
        correctedAt: null,
      },
      notification: { mosque: { id: mosque.id, name: mosque.name }, prayer: 'DHUHR', prayerDate },
    });
    expect(JSON.stringify(tested.notification), 'never the name in a notification (ADR 0004)').not.toContain(
      deceasedName,
    );

    await test.step('nothing but the time of the test is written', async () => {
      expect(await announcementCount(db, mosque.id), 'no announcement').toBe(0);
      expect(await announcementsNamed(db, deceasedName), 'the name is stored nowhere').toBe(0);
      const row = await publisherRow(db, publisher.id);
      expect(row.trusted_at).toBeNull();
      expect(BigInt((row.test_announcement_at as Date).getTime())).toBe(
        storedMicros(tested.testAnnouncementAt) / 1000n,
      );
      const audit = await auditRows(db, publisher.id);
      expect(
        audit.map(({ action, actor_kind, actor_id, changed_fields }) => ({
          action,
          actor_kind,
          actor_id,
          changed_fields,
        })),
      ).toEqual([
        {
          action: 'PUBLISHER_TEST_ANNOUNCEMENT',
          actor_kind: 'PUBLISHER',
          actor_id: publisher.id,
          changed_fields: ['test_announcement_at'],
        },
      ]);
      expect(audit[0]?.text).not.toContain(deceasedName);
    });

    await test.step('a real announcement still waits for the team (E1)', async () => {
      const real = await request.post(PUBLISHER_ANNOUNCEMENTS, { headers: publisher.headers, data: body });

      await expectProblem(real, {
        status: 403,
        type: '/problems/publisher-not-confirmed',
        title: 'Publisher not confirmed',
      });
      expect(await announcementCount(db, mosque.id)).toBe(0);
    });
  });

  test('E1 refuses in test mode a name that does not start with "Fictif", and records no test', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque);
    const deceasedName = markerLast();

    const response = await request.post(TEST_ANNOUNCEMENTS, {
      headers: publisher.headers,
      data: announcementBody(mosque.id, { ...CONSENT, deceasedName }),
    });

    await expectRefused(response, [{ parameter: 'deceasedName', message: 'must start with "Fictif" in test mode' }], {
      db,
      mosqueId: mosque.id,
      sent: [deceasedName],
    });
    expect((await publisherRow(db, publisher.id)).test_announcement_at).toBeNull();
    expect(await auditRows(db, publisher.id)).toEqual([]);
  });

  test('E1 checks the test announcement as a real one: the same errors, and the organization of the account only', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const other = await portal.mosque();
    const untrusted = await portal.seedPublisher(mosque);
    const trusted = await portal.seedPublisher(mosque, { trusted: true });
    const body = announcementBody(mosque.id, {
      prayerDate: addDays(todayInBrussels(), 30),
      estimatedTime: '9h30',
      gender: null,
      burial: { kind: 'REPATRIATION' },
    });

    const tested = await request.post(TEST_ANNOUNCEMENTS, { headers: untrusted.headers, data: body });
    const real = await request.post(PUBLISHER_ANNOUNCEMENTS, { headers: trusted.headers, data: body });

    const errors = [
      { parameter: 'prayerDate', message: WITHIN_10_DAYS },
      { parameter: 'estimatedTime', message: 'must be HH:MM' },
      { parameter: 'gender', message: 'is required' },
      { parameter: 'burial.country', message: 'is required' },
    ];
    await expectRefused(tested, errors, { db, mosqueId: mosque.id, sent: ['9h30'] });
    await expectRefused(real, errors, { db, mosqueId: mosque.id, sent: ['9h30'] });
    expect((await publisherRow(db, untrusted.id)).test_announcement_at, 'a refused test is no test').toBeNull();

    const elsewhere = await request.post(TEST_ANNOUNCEMENTS, {
      headers: untrusted.headers,
      data: announcementBody(other.id),
    });
    await expectRefused(elsewhere, [{ parameter: 'organizationId', message: 'not a publisher of this organization' }], {
      db,
      mosqueId: other.id,
    });
  });

  test('E1 keeps the time of the last test announcement', async ({ request, portal, db }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque);
    const test1 = await request.post(TEST_ANNOUNCEMENTS, {
      headers: publisher.headers,
      data: announcementBody(mosque.id),
    });
    const first = ((await test1.json()) as TestAnnouncement).testAnnouncementAt;

    const test2 = await request.post(TEST_ANNOUNCEMENTS, {
      headers: publisher.headers,
      data: announcementBody(mosque.id),
    });

    const second = ((await test2.json()) as TestAnnouncement).testAnnouncementAt;
    expect(storedMicros(second)).toBeGreaterThan(storedMicros(first));
    const stored = (await publisherRow(db, publisher.id)).test_announcement_at as Date;
    expect(BigInt(stored.getTime())).toBe(storedMicros(second) / 1000n);
    expect((await auditRows(db, publisher.id)).map((row) => row.action)).toEqual([
      'PUBLISHER_TEST_ANNOUNCEMENT',
      'PUBLISHER_TEST_ANNOUNCEMENT',
    ]);
  });
});

test.describe('Broadcast off (ADR 0004, point 1; C3)', () => {
  test('C3 sends nothing to the fake FCM after real publications, anonymous or named', async ({ request, portal }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const anonymous = await portal.publish(publisher, announcementBody(mosque.id));
    const named = await portal.publish(
      publisher,
      announcementBody(mosque.id, { ...CONSENT, deceasedName: fictitiousName() }),
    );

    const messages = await messagesFromTheBackend(request);

    const identifiers = [anonymous, named].flatMap(({ announcement }) => [announcement.id, announcement.shortId]);
    expect(
      messages.filter((message) => identifiers.some((identifier) => JSON.stringify(message).includes(identifier))),
      'no message about these announcements',
    ).toEqual([]);
    expect(messages, 'no message from the backend at all').toEqual([]);
  });
});

// Defects found by these tests, reported to the lead and fixed in the backend: each test stays as a regression test.
test.describe('Defects reported with the M2-17 e2e (fixed)', () => {
  test('D-S3-2 reports a field of the wrong JSON type with the other errors of the body (M2-17, section 5.1)', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const deceasedName = fictitiousName();

    const response = await request.post(PUBLISHER_ANNOUNCEMENTS, {
      headers: publisher.headers,
      data: announcementBody(mosque.id, { prayerDate: 20261103, gender: 'OTHER', deceasedName }),
    });

    await expectRefused(
      response,
      [
        { parameter: 'prayerDate', message: 'must be a date, YYYY-MM-DD' },
        { parameter: 'gender', message: 'must be one of MALE, FEMALE' },
        { parameter: 'deceasedName', message: 'requires consentName' },
      ],
      { db, mosqueId: mosque.id, sent: [DECEASED_NAME_MARKER.trim(), '20261103', 'OTHER'] },
    );
  });

  test('D-S3-2 reports each field of the wrong JSON type on its own name, with the other errors, never quoting it', async ({
    request,
    portal,
    db,
  }) => {
    const mosque = await portal.mosque();
    const publisher = await portal.seedPublisher(mosque, { trusted: true });
    const cases: { field: string; value: unknown; message: string }[] = [
      { field: 'mosqueId', value: true, message: 'invalid value' },
      { field: 'prayerDate', value: 20261103, message: 'must be a date, YYYY-MM-DD' },
      { field: 'estimatedTime', value: 1330, message: 'must be HH:MM' },
      { field: 'ceremonyLanguage', value: 1, message: 'must be an ISO 639-1 code in lower case' },
      { field: 'consentName', value: 'true', message: 'must be true or false' },
    ];

    for (const { field, value, message } of cases) {
      await test.step(`${field}: ${JSON.stringify(value)}`, async () => {
        const response = await request.post(PUBLISHER_ANNOUNCEMENTS, {
          headers: publisher.headers,
          data: announcementBody(mosque.id, { [field]: value, gender: 'OTHER' }),
        });

        const fieldError = { parameter: field, message };
        const genderError = { parameter: 'gender', message: 'must be one of MALE, FEMALE' };
        // The errors in the order of the fields of the body: gender comes after the time and before the language.
        const genderFirst = ['ceremonyLanguage', 'consentName'].includes(field);
        await expectRefused(response, genderFirst ? [genderError, fieldError] : [fieldError, genderError], {
          db,
          mosqueId: mosque.id,
          sent: ['OTHER'],
        });
      });
    }
  });
});

import { randomUUID } from 'node:crypto';

import type { APIRequestContext, APIResponse } from '@playwright/test';
import type { Pool } from 'pg';

import { bearer, ME, NO_STORE } from '../../support/auth';
import { checklist, CHECKLISTS, type Checklists, TEST_REGION } from '../../support/checklists';
import { CEMETERIES, COMMUNES, ORGANIZATIONS } from '../../support/content-api';
import { E2E_COMMENT_MARKER, makeAdmin, markTestAnnouncement } from '../../support/db';
import {
  daysAgo,
  type Directory,
  E2E_SOURCE,
  localized,
  reviewed,
  type SeededCemetery,
  type SeededOrganization,
} from '../../support/directory';
import { expect, test, type Users } from '../../support/fixtures';
import { internalToken } from '../../support/env';
import type { Portal } from '../../support/publishers';
import { signIdToken } from '../../support/firebase';
import { addDays, todayInBrussels } from '../../support/time';
import {
  expectDocumentedBody,
  fetchOpenApi,
  type OpenApiDocument,
  type Operation,
  operationsOf,
  schemaValidator,
} from '../../support/openapi';

// Contract check, ported from StageKamp (ADR 0001): every operation of /v3/api-docs answers each of its documented
// responses with the documented status, media type, headers and schema. A new operation or response fails the check
// until it gets a request below. (Every other test checks the answers it gets too: support/contract.ts.)

interface Context {
  request: APIRequestContext;
  directory: Directory;
  organization: SeededOrganization;
  cemetery: SeededCemetery;
  users: Users;
  db: Pool;
  /** A mosque of the test, which publishers publish for (M2-15). */
  mosque: SeededOrganization;
  /** The Authorization header of an admin of the test: is_admin set by SQL. */
  admin: Record<string, string>;
  /** Publishers linked in SQL, which spend nothing of the invitation rate limit (support/invitation-budget.ts). */
  portal: Portal;
}

/** For each documented status of an operation, a request that gets it. */
type Recipe = Record<string, (context: Context) => Promise<APIResponse>>;

/** The request again, with the ETag of its first answer in If-None-Match. */
async function notModified(request: APIRequestContext, path: string, params: Record<string, string>) {
  const etag = (await request.get(path, { params })).headers().etag ?? '';
  return request.get(path, { params, headers: { 'if-none-match': etag } });
}

const UNDECIDED = `${CHECKLISTS}/${TEST_REGION}/UNDECIDED`;

const INVITATION = `${ME}/invitation`;
const ADMIN_PUBLISHERS = '/api/v1/admin/publishers';

/** The body of a new publisher, with manifestly fictitious values (privacy review of the sprint 3 specs, P14). */
function publisherBody(organizationId: string): Record<string, string> {
  return {
    organizationId,
    referenceName: 'Fictif Référent',
    referencePhone: '+32000000001',
    verificationMethod: 'PHONE_CALL',
    verificationKind: 'BCE',
    verificationNumber: '0000000000',
  };
}

/** A JSON body padded with spaces beyond the 4096 bytes the account, publisher and admin routes read. */
function oversized(body: object): { data: string; headers: Record<string, string> } {
  return { data: JSON.stringify(body).padEnd(5_000, ' '), headers: { 'content-type': 'application/json' } };
}

/** A publisher of the test's mosque, created by the admin: its id and its invitation code. */
async function createPublisher({ request, admin, mosque }: Context): Promise<{ id: string; code: string }> {
  const response = await request.post(ADMIN_PUBLISHERS, { headers: admin, data: publisherBody(mosque.id) });
  expect(response.status(), await response.text()).toBe(201);
  const body = (await response.json()) as { publisher: { id: string }; invitationCode: string };
  return { id: body.publisher.id, code: body.invitationCode };
}

/** A publisher of the test's mosque, linked to a new user by its code: its id and the user's Authorization header. */
async function redeemedPublisher(context: Context): Promise<{ id: string; user: Record<string, string> }> {
  const { id, code } = await createPublisher(context);
  const user = bearer(await signIdToken(context.users.uid()));
  const response = await context.request.post(INVITATION, { headers: user, data: { code } });
  expect(response.status(), await response.text()).toBe(200);
  return { id, user };
}

/**
 * A publisher of the test's mosque linked to a new user in SQL, for the recipes that need a publisher, not the invitation:
 * the global limit of 30 attempts a minute is shared by the whole run (support/invitation-budget.ts).
 */
async function linkedPublisher(
  context: Context,
  options?: { trusted?: boolean },
): Promise<{ id: string; user: Record<string, string> }> {
  const { id, headers } = await context.portal.seedPublisher({ id: context.mosque.id }, options);
  return { id, user: headers };
}

const PUBLISHER_ANNOUNCEMENTS = '/api/v1/publisher/announcements';
const TEST_ANNOUNCEMENTS = `${PUBLISHER_ANNOUNCEMENTS}/test`;

/**
 * An anonymous announcement of the test's mosque for tomorrow's Dhuhr (M2-17): tomorrow is within the window whatever
 * side of midnight in Brussels the backend reads the clock on.
 */
function announcementBody(mosqueId: string): Record<string, unknown> {
  return {
    organizationId: mosqueId,
    mosqueId,
    prayerDate: addDays(todayInBrussels(), 1),
    prayer: 'DHUHR',
    gender: 'MALE',
    burial: { kind: 'UNKNOWN' },
  };
}

/**
 * A publisher of the test's mosque that made its test announcement and was confirmed by the team (E1), in SQL: its user.
 * The whole confirmation through the API is in admin-publishers.spec.ts.
 */
async function confirmedPublisher(context: Context): Promise<Record<string, string>> {
  return (await linkedPublisher(context, { trusted: true })).user;
}

/** An announcement published by a new confirmed publisher of the test's mosque: its id, its publisher and its link's token. */
async function publishedAnnouncement(
  context: Context,
): Promise<{ id: string; shortId: string; user: Record<string, string>; token: string }> {
  const user = await confirmedPublisher(context);
  const response = await context.request.post(PUBLISHER_ANNOUNCEMENTS, {
    headers: user,
    data: announcementBody(context.mosque.id),
  });
  expect(response.status(), await response.text()).toBe(201);
  const body = (await response.json()) as { announcement: { id: string; shortId: string }; withdrawalUrl: string };
  return {
    id: body.announcement.id,
    shortId: body.announcement.shortId,
    user,
    token: body.withdrawalUrl.split('/').pop() ?? '',
  };
}

/** An announcement published, then withdrawn by its publisher: every change answers 409. */
async function withdrawnAnnouncement(
  context: Context,
): Promise<{ id: string; shortId: string; user: Record<string, string> }> {
  const { id, shortId, user } = await publishedAnnouncement(context);
  const response = await context.request.post(`${PUBLISHER_ANNOUNCEMENTS}/${id}/withdrawal`, { headers: user });
  expect(response.status(), await response.text()).toBe(200);
  return { id, shortId, user };
}

const ADMIN_ANNOUNCEMENTS = '/api/v1/admin/announcements';
const INTERNAL_WITHDRAWALS = '/api/v1/internal/withdrawals';
const INTERNAL_PREVIEW = `${INTERNAL_WITHDRAWALS}/preview`;
const TEST_CLOCK = '/api/v1/internal/test-clock';

/** The header of the internal routes, read by the public pages only (M2-19). */
function internal(): Record<string, string> {
  return { 'x-janaza-internal-token': internalToken() };
}

/** A body padded with spaces beyond the 1024 bytes an internal route reads. */
function oversizedInternal(body: object): { data: string; headers: Record<string, string> } {
  return {
    data: JSON.stringify(body).padEnd(1_100, ' '),
    headers: { 'content-type': 'application/json', ...internal() },
  };
}

const FEED = '/api/v1/announcements';
const INTERNAL_ANNOUNCEMENTS = '/api/v1/internal/announcements';
const ADMIN_REPORTS = '/api/v1/admin/reports';
const ADMIN_NOTIFICATIONS = '/api/v1/admin/notifications';
const PUBLISHER_NOTIFICATIONS = '/api/v1/publisher/notifications';

/**
 * A pending report on a new announcement of the test's mosque, written in SQL (M2-21): the route of the reports spends the
 * global limit of the whole run (support/report-budget.ts). Its comment holds the marker of the cleanup.
 */
async function pendingReport(context: Context): Promise<string> {
  const { id } = await publishedAnnouncement(context);
  const { rows } = await context.db.query<{ id: string }>(
    `insert into report (announcement_id, type, comment, created_at, expires_at)
     select id, 'WITHDRAWAL_REQUEST', $2, created_at, expires_at from announcement where id = $1
     returning id`,
    [id, `Fictif Testeur (${E2E_COMMENT_MARKER}contract)`],
  );
  const [row] = rows;
  if (!row) throw new Error('the report was not inserted');
  return row.id;
}

/**
 * An announcement withdrawn through its family's link (M2-19), which tells the team and the publishing organization: the
 * user of a publisher of that organization, and the ids of both notifications.
 */
async function notifiedWithdrawal(
  context: Context,
): Promise<{ user: Record<string, string>; team: string; organization: string }> {
  const { id, user, token } = await publishedAnnouncement(context);
  const response = await context.request.post(INTERNAL_WITHDRAWALS, { headers: internal(), data: { token } });
  expect(response.status(), await response.text()).toBe(204);
  const { rows } = await context.db.query<{ id: string; audience: string }>(
    'select id, audience from internal_notification where announcement_id = $1',
    [id],
  );
  const team = rows.find((row) => row.audience === 'TEAM')?.id;
  const organization = rows.find((row) => row.audience === 'ORGANIZATION')?.id;
  if (team === undefined || organization === undefined) throw new Error('both notifications were not written');
  return { user, team, organization };
}

/** The answer to the invitation code of a user that already tried 5 codes in 15 minutes. */
async function sixthAttempt({ request, users }: Context): Promise<APIResponse> {
  const user = bearer(await signIdToken(users.uid()));
  for (let attempt = 1; attempt <= 5; attempt++) {
    expect((await request.post(INVITATION, { headers: user, data: { code: 'UUUU-UUUU-UUUU' } })).status()).toBe(400);
  }
  return request.post(INVITATION, { headers: user, data: { code: 'UUUU-UUUU-UUUU' } });
}

/** A user without any role. */
async function nobody({ users }: Context): Promise<Record<string, string>> {
  return bearer(await signIdToken(users.uid()));
}

/** UNDECIDED with the comparison of a destination: every view of the checklist schema has a value. */
async function comparedChecklists(checklists: Checklists): Promise<void> {
  await checklists.insert(checklist('UNDECIDED'));
  await checklists.insert(checklist('REPATRIATION_MA', { status: 'DRAFT' }));
}

const recipes: Record<string, Recipe> = {
  'GET /api/v1/checklists/{region}/{destination}': {
    // The test inserts the checklists of comparedChecklists first.
    200: ({ request }) => request.get(UNDECIDED, { params: { lang: 'NL' } }),
    304: ({ request }) => notModified(request, UNDECIDED, { lang: 'FR' }),
    400: ({ request }) => request.get(UNDECIDED, { params: { lang: 'EN' } }),
    404: ({ request }) => request.get(`${CHECKLISTS}/${TEST_REGION}/REPATRIATION_OTHER`, { params: { lang: 'FR' } }),
  },
  'GET /api/v1/organizations': {
    200: ({ request, directory }) =>
      request.get(ORGANIZATIONS, { params: { lang: 'NL', commune: directory.sandbox.communeNis, limit: 2 } }),
    304: ({ request, directory }) =>
      notModified(request, ORGANIZATIONS, { lang: 'FR', commune: directory.sandbox.communeNis }),
    400: ({ request }) => request.get(ORGANIZATIONS, { params: { lang: 'FR', limit: 0 } }),
  },
  'GET /api/v1/organizations/{id}': {
    200: ({ request, organization }) => request.get(`${ORGANIZATIONS}/${organization.id}`, { params: { lang: 'NL' } }),
    304: ({ request, organization }) => notModified(request, `${ORGANIZATIONS}/${organization.id}`, { lang: 'FR' }),
    400: ({ request }) => request.get(`${ORGANIZATIONS}/not-a-uuid`, { params: { lang: 'FR' } }),
    404: ({ request }) => request.get(`${ORGANIZATIONS}/${randomUUID()}`, { params: { lang: 'FR' } }),
  },
  'GET /api/v1/cemeteries': {
    200: ({ request, directory }) =>
      request.get(CEMETERIES, {
        params: new URLSearchParams([
          ['lang', 'NL'],
          ['commune', directory.sandbox.communeNis],
          ['status', 'EXISTING'],
          ['status', 'PLANNED'],
        ]),
      }),
    304: ({ request, directory }) =>
      notModified(request, CEMETERIES, { lang: 'FR', commune: directory.sandbox.communeNis }),
    400: ({ request }) => request.get(CEMETERIES, { params: { lang: 'FR', shroudAllowed: 'false' } }),
  },
  'GET /api/v1/cemeteries/{key}': {
    200: ({ request, cemetery }) => request.get(`${CEMETERIES}/${cemetery.key}`, { params: { lang: 'NL' } }),
    304: ({ request, cemetery }) => notModified(request, `${CEMETERIES}/${cemetery.key}`, { lang: 'FR' }),
    400: ({ request }) => request.get(`${CEMETERIES}/Bad_Key`, { params: { lang: 'FR' } }),
    404: ({ request }) => request.get(`${CEMETERIES}/cimetiere-inconnu-fictif`, { params: { lang: 'FR' } }),
  },
  'GET /api/v1/communes': {
    200: ({ request }) => request.get(COMMUNES, { params: { region: 'BRUSSELS' } }),
    304: ({ request }) => notModified(request, COMMUNES, { region: 'BRUSSELS' }),
    400: ({ request }) => request.get(COMMUNES, { params: { region: 'XYZ' } }),
  },
  'POST /api/v1/reports': {
    201: ({ request, cemetery }) =>
      request.post('/api/v1/reports', {
        data: { cemeteryKey: cemetery.key, type: 'OTHER', comment: `Fictif Testeur (${E2E_COMMENT_MARKER}contract)` },
      }),
    400: ({ request }) => request.post('/api/v1/reports', { data: { type: 'OTHER' } }),
    413: ({ request, cemetery }) =>
      request.post('/api/v1/reports', {
        data: { cemeteryKey: cemetery.key, type: 'OTHER', comment: 'x'.repeat(5_000) },
      }),
    415: ({ request }) =>
      request.post('/api/v1/reports', { data: 'type=OTHER', headers: { 'content-type': 'text/plain' } }),
  },
  // Accounts, publishers and admins (M2-15): 401 without a token, 403 with a token without the role.
  'GET /api/v1/me': {
    // A publisher, so that the list of publishers has content.
    200: async (context) => context.request.get(ME, { headers: (await linkedPublisher(context)).user }),
    401: ({ request }) => request.get(ME),
  },
  'POST /api/v1/me/invitation': {
    200: async (context) =>
      context.request.post(INVITATION, {
        headers: await nobody(context),
        data: { code: (await createPublisher(context)).code },
      }),
    400: async (context) =>
      context.request.post(INVITATION, { headers: await nobody(context), data: { code: 'UUUU' } }),
    401: ({ request }) => request.post(INVITATION, { data: { code: 'UUUU-UUUU-UUUU' } }),
    409: async (context) => {
      const { user } = await linkedPublisher(context);
      return context.request.post(INVITATION, { headers: user, data: { code: (await createPublisher(context)).code } });
    },
    413: async (context) => {
      const body = oversized({ code: 'UUUU-UUUU-UUUU' });
      return context.request.post(INVITATION, { ...body, headers: { ...body.headers, ...(await nobody(context)) } });
    },
    429: sixthAttempt,
  },
  'POST /api/v1/admin/publishers': {
    201: ({ request, admin, mosque }) =>
      request.post(ADMIN_PUBLISHERS, { headers: admin, data: publisherBody(mosque.id) }),
    400: ({ request, admin }) => request.post(ADMIN_PUBLISHERS, { headers: admin, data: {} }),
    401: ({ request, mosque }) => request.post(ADMIN_PUBLISHERS, { data: publisherBody(mosque.id) }),
    403: async (context) =>
      context.request.post(ADMIN_PUBLISHERS, {
        headers: await nobody(context),
        data: publisherBody(context.mosque.id),
      }),
    413: ({ request, admin, mosque }) => {
      const body = oversized(publisherBody(mosque.id));
      return request.post(ADMIN_PUBLISHERS, { ...body, headers: { ...body.headers, ...admin } });
    },
  },
  'GET /api/v1/admin/publishers': {
    200: async (context) => {
      await linkedPublisher(context);
      return context.request.get(ADMIN_PUBLISHERS, {
        headers: context.admin,
        params: { organizationId: context.mosque.id },
      });
    },
    400: ({ request, admin }) => request.get(ADMIN_PUBLISHERS, { headers: admin, params: { limit: 0 } }),
    401: ({ request }) => request.get(ADMIN_PUBLISHERS),
    403: async (context) => context.request.get(ADMIN_PUBLISHERS, { headers: await nobody(context) }),
  },
  'GET /api/v1/admin/publishers/{id}': {
    200: async (context) =>
      context.request.get(`${ADMIN_PUBLISHERS}/${(await linkedPublisher(context)).id}`, { headers: context.admin }),
    400: ({ request, admin }) => request.get(`${ADMIN_PUBLISHERS}/not-a-uuid`, { headers: admin }),
    401: ({ request }) => request.get(`${ADMIN_PUBLISHERS}/${randomUUID()}`),
    403: async (context) =>
      context.request.get(`${ADMIN_PUBLISHERS}/${randomUUID()}`, { headers: await nobody(context) }),
    404: ({ request, admin }) => request.get(`${ADMIN_PUBLISHERS}/${randomUUID()}`, { headers: admin }),
  },
  'POST /api/v1/admin/publishers/{id}/invitation': {
    201: async (context) =>
      context.request.post(`${ADMIN_PUBLISHERS}/${(await createPublisher(context)).id}/invitation`, {
        headers: context.admin,
      }),
    400: ({ request, admin }) => request.post(`${ADMIN_PUBLISHERS}/not-a-uuid/invitation`, { headers: admin }),
    401: ({ request }) => request.post(`${ADMIN_PUBLISHERS}/${randomUUID()}/invitation`),
    403: async (context) =>
      context.request.post(`${ADMIN_PUBLISHERS}/${randomUUID()}/invitation`, { headers: await nobody(context) }),
    404: ({ request, admin }) => request.post(`${ADMIN_PUBLISHERS}/${randomUUID()}/invitation`, { headers: admin }),
    // Linked to an account: no new code.
    409: async (context) =>
      context.request.post(`${ADMIN_PUBLISHERS}/${(await linkedPublisher(context)).id}/invitation`, {
        headers: context.admin,
      }),
  },
  'POST /api/v1/admin/publishers/{id}/trust': {
    200: async (context) => {
      // Linked by its code: the test announcement must come after the link, in audit_log (M2-15, section 2.1).
      const { id } = await redeemedPublisher(context);
      await markTestAnnouncement(context.db, id);
      return context.request.post(`${ADMIN_PUBLISHERS}/${id}/trust`, { headers: context.admin });
    },
    400: ({ request, admin }) => request.post(`${ADMIN_PUBLISHERS}/not-a-uuid/trust`, { headers: admin }),
    401: ({ request }) => request.post(`${ADMIN_PUBLISHERS}/${randomUUID()}/trust`),
    403: async (context) =>
      context.request.post(`${ADMIN_PUBLISHERS}/${randomUUID()}/trust`, { headers: await nobody(context) }),
    404: ({ request, admin }) => request.post(`${ADMIN_PUBLISHERS}/${randomUUID()}/trust`, { headers: admin }),
    // Without its test announcement (E1).
    409: async (context) =>
      context.request.post(`${ADMIN_PUBLISHERS}/${(await linkedPublisher(context)).id}/trust`, {
        headers: context.admin,
      }),
  },
  'POST /api/v1/admin/publishers/{id}/revocation': {
    200: async (context) =>
      context.request.post(`${ADMIN_PUBLISHERS}/${(await linkedPublisher(context)).id}/revocation`, {
        headers: context.admin,
      }),
    400: ({ request, admin }) => request.post(`${ADMIN_PUBLISHERS}/not-a-uuid/revocation`, { headers: admin }),
    401: ({ request }) => request.post(`${ADMIN_PUBLISHERS}/${randomUUID()}/revocation`),
    403: async (context) =>
      context.request.post(`${ADMIN_PUBLISHERS}/${randomUUID()}/revocation`, { headers: await nobody(context) }),
    404: ({ request, admin }) => request.post(`${ADMIN_PUBLISHERS}/${randomUUID()}/revocation`, { headers: admin }),
  },
  // Announcements of the publisher portal (M2-17): 403 without an active publisher row.
  'POST /api/v1/publisher/announcements': {
    201: async (context) =>
      context.request.post(PUBLISHER_ANNOUNCEMENTS, {
        headers: await confirmedPublisher(context),
        data: announcementBody(context.mosque.id),
      }),
    400: async (context) =>
      context.request.post(PUBLISHER_ANNOUNCEMENTS, {
        headers: await confirmedPublisher(context),
        data: { ...announcementBody(context.mosque.id), gender: 'OTHER' },
      }),
    401: ({ request, mosque }) => request.post(PUBLISHER_ANNOUNCEMENTS, { data: announcementBody(mosque.id) }),
    403: async (context) =>
      context.request.post(PUBLISHER_ANNOUNCEMENTS, {
        headers: await nobody(context),
        data: announcementBody(context.mosque.id),
      }),
    413: async (context) => {
      const body = oversized(announcementBody(context.mosque.id));
      const { user } = await linkedPublisher(context);
      return context.request.post(PUBLISHER_ANNOUNCEMENTS, { ...body, headers: { ...body.headers, ...user } });
    },
    415: async (context) =>
      context.request.post(PUBLISHER_ANNOUNCEMENTS, {
        data: 'prayer=DHUHR',
        headers: { 'content-type': 'text/plain', ...(await linkedPublisher(context)).user },
      }),
  },
  'POST /api/v1/publisher/announcements/test': {
    200: async (context) =>
      context.request.post(TEST_ANNOUNCEMENTS, {
        headers: (await linkedPublisher(context)).user,
        data: announcementBody(context.mosque.id),
      }),
    400: async (context) =>
      context.request.post(TEST_ANNOUNCEMENTS, { headers: (await linkedPublisher(context)).user, data: {} }),
    401: ({ request, mosque }) => request.post(TEST_ANNOUNCEMENTS, { data: announcementBody(mosque.id) }),
    403: async (context) =>
      context.request.post(TEST_ANNOUNCEMENTS, {
        headers: await nobody(context),
        data: announcementBody(context.mosque.id),
      }),
    413: async (context) => {
      const body = oversized(announcementBody(context.mosque.id));
      const { user } = await linkedPublisher(context);
      return context.request.post(TEST_ANNOUNCEMENTS, { ...body, headers: { ...body.headers, ...user } });
    },
    415: async (context) =>
      context.request.post(TEST_ANNOUNCEMENTS, {
        data: 'prayer=DHUHR',
        headers: { 'content-type': 'text/plain', ...(await linkedPublisher(context)).user },
      }),
  },
  // Corrections, anonymisation, withdrawal and the withdrawal link (M2-18, M2-19): 404 out of the publisher's scope, 409
  // once withdrawn.
  'PATCH /api/v1/publisher/announcements/{id}': {
    200: async (context) => {
      const { id, user } = await publishedAnnouncement(context);
      return context.request.patch(`${PUBLISHER_ANNOUNCEMENTS}/${id}`, {
        headers: user,
        data: { estimatedTime: '13:30' },
      });
    },
    400: async (context) => {
      const { id, user } = await publishedAnnouncement(context);
      return context.request.patch(`${PUBLISHER_ANNOUNCEMENTS}/${id}`, { headers: user, data: { prayer: null } });
    },
    401: ({ request }) => request.patch(`${PUBLISHER_ANNOUNCEMENTS}/${randomUUID()}`, { data: {} }),
    403: async (context) =>
      context.request.patch(`${PUBLISHER_ANNOUNCEMENTS}/${randomUUID()}`, { headers: await nobody(context), data: {} }),
    404: async (context) =>
      context.request.patch(`${PUBLISHER_ANNOUNCEMENTS}/${randomUUID()}`, {
        headers: (await linkedPublisher(context)).user,
        data: {},
      }),
    409: async (context) => {
      const { id, user } = await withdrawnAnnouncement(context);
      return context.request.patch(`${PUBLISHER_ANNOUNCEMENTS}/${id}`, { headers: user, data: {} });
    },
    413: async (context) => {
      const body = oversized({});
      const { user } = await linkedPublisher(context);
      return context.request.patch(`${PUBLISHER_ANNOUNCEMENTS}/${randomUUID()}`, {
        ...body,
        headers: { ...body.headers, ...user },
      });
    },
    415: async (context) =>
      context.request.patch(`${PUBLISHER_ANNOUNCEMENTS}/${randomUUID()}`, {
        data: 'prayer=DHUHR',
        headers: { 'content-type': 'text/plain', ...(await linkedPublisher(context)).user },
      }),
  },
  ...Object.fromEntries(
    ['anonymisation', 'withdrawal', 'withdrawal-link'].map((action) => [
      `POST /api/v1/publisher/announcements/{id}/${action}`,
      {
        200: async (context: Context) => {
          const { id, user } = await publishedAnnouncement(context);
          return context.request.post(`${PUBLISHER_ANNOUNCEMENTS}/${id}/${action}`, { headers: user });
        },
        400: async (context: Context) =>
          context.request.post(`${PUBLISHER_ANNOUNCEMENTS}/not-a-uuid/${action}`, {
            headers: (await linkedPublisher(context)).user,
          }),
        401: ({ request }: Context) => request.post(`${PUBLISHER_ANNOUNCEMENTS}/${randomUUID()}/${action}`),
        403: async (context: Context) =>
          context.request.post(`${PUBLISHER_ANNOUNCEMENTS}/${randomUUID()}/${action}`, {
            headers: await nobody(context),
          }),
        404: async (context: Context) =>
          context.request.post(`${PUBLISHER_ANNOUNCEMENTS}/${randomUUID()}/${action}`, {
            headers: (await linkedPublisher(context)).user,
          }),
        409: async (context: Context) => {
          const { id, user } = await withdrawnAnnouncement(context);
          return context.request.post(`${PUBLISHER_ANNOUNCEMENTS}/${id}/${action}`, { headers: user });
        },
      } satisfies Recipe,
    ]),
  ),
  'PATCH /api/v1/admin/announcements/{id}': {
    200: async (context) =>
      context.request.patch(`${ADMIN_ANNOUNCEMENTS}/${(await publishedAnnouncement(context)).id}`, {
        headers: context.admin,
        data: { ceremonyLanguage: 'ar' },
      }),
    400: async (context) =>
      context.request.patch(`${ADMIN_ANNOUNCEMENTS}/${(await publishedAnnouncement(context)).id}`, {
        headers: context.admin,
        data: { gender: null },
      }),
    401: ({ request }) => request.patch(`${ADMIN_ANNOUNCEMENTS}/${randomUUID()}`, { data: {} }),
    403: async (context) =>
      context.request.patch(`${ADMIN_ANNOUNCEMENTS}/${randomUUID()}`, { headers: await nobody(context), data: {} }),
    404: ({ request, admin }) => request.patch(`${ADMIN_ANNOUNCEMENTS}/${randomUUID()}`, { headers: admin, data: {} }),
    409: async (context) =>
      context.request.patch(`${ADMIN_ANNOUNCEMENTS}/${(await withdrawnAnnouncement(context)).id}`, {
        headers: context.admin,
        data: {},
      }),
    413: ({ request, admin }) => {
      const body = oversized({});
      return request.patch(`${ADMIN_ANNOUNCEMENTS}/${randomUUID()}`, {
        ...body,
        headers: { ...body.headers, ...admin },
      });
    },
    415: ({ request, admin }) =>
      request.patch(`${ADMIN_ANNOUNCEMENTS}/${randomUUID()}`, {
        data: 'gender=MALE',
        headers: { 'content-type': 'text/plain', ...admin },
      }),
  },
  ...Object.fromEntries(
    ['anonymisation', 'withdrawal'].map((action) => [
      `POST /api/v1/admin/announcements/{id}/${action}`,
      {
        200: async (context: Context) =>
          context.request.post(`${ADMIN_ANNOUNCEMENTS}/${(await publishedAnnouncement(context)).id}/${action}`, {
            headers: context.admin,
          }),
        400: ({ request, admin }: Context) =>
          request.post(`${ADMIN_ANNOUNCEMENTS}/not-a-uuid/${action}`, { headers: admin }),
        401: ({ request }: Context) => request.post(`${ADMIN_ANNOUNCEMENTS}/${randomUUID()}/${action}`),
        403: async (context: Context) =>
          context.request.post(`${ADMIN_ANNOUNCEMENTS}/${randomUUID()}/${action}`, { headers: await nobody(context) }),
        404: ({ request, admin }: Context) =>
          request.post(`${ADMIN_ANNOUNCEMENTS}/${randomUUID()}/${action}`, { headers: admin }),
        409: async (context: Context) =>
          context.request.post(`${ADMIN_ANNOUNCEMENTS}/${(await withdrawnAnnouncement(context)).id}/${action}`, {
            headers: context.admin,
          }),
      } satisfies Recipe,
    ]),
  ),
  // The family's withdrawal link (M2-19): the internal token in a header, the token of the link in the body.
  'POST /api/v1/internal/withdrawals/preview': {
    200: async (context) =>
      context.request.post(INTERNAL_PREVIEW, {
        headers: internal(),
        data: { token: (await publishedAnnouncement(context)).token },
      }),
    400: ({ request }) =>
      request.post(INTERNAL_PREVIEW, { data: '{', headers: { 'content-type': 'application/json', ...internal() } }),
    404: ({ request }) =>
      request.post(INTERNAL_PREVIEW, { headers: internal(), data: { token: 'UUUUUUUUUUUUUUUUUUUUUU' } }),
    413: ({ request }) => request.post(INTERNAL_PREVIEW, oversizedInternal({ token: 'UUUUUUUUUUUUUUUUUUUUUU' })),
    415: ({ request }) =>
      request.post(INTERNAL_PREVIEW, { data: 'token=x', headers: { 'content-type': 'text/plain', ...internal() } }),
  },
  'POST /api/v1/internal/withdrawals': {
    204: async (context) =>
      context.request.post(INTERNAL_WITHDRAWALS, {
        headers: internal(),
        data: { token: (await publishedAnnouncement(context)).token },
      }),
    400: ({ request }) =>
      request.post(INTERNAL_WITHDRAWALS, { data: '{', headers: { 'content-type': 'application/json', ...internal() } }),
    404: ({ request }) =>
      request.post(INTERNAL_WITHDRAWALS, { headers: internal(), data: { token: 'UUUUUUUUUUUUUUUUUUUUUU' } }),
    413: ({ request }) => request.post(INTERNAL_WITHDRAWALS, oversizedInternal({ token: 'UUUUUUUUUUUUUUUUUUUUUU' })),
    415: ({ request }) =>
      request.post(INTERNAL_WITHDRAWALS, { data: 'token=x', headers: { 'content-type': 'text/plain', ...internal() } }),
  },
  // The public feed and the page of an announcement (M2-21): without an account, the internal token for the page.
  'GET /api/v1/announcements': {
    200: async (context) => {
      await publishedAnnouncement(context);
      return context.request.get(FEED, { params: { organizationId: context.mosque.id } });
    },
    400: ({ request }) => request.get(FEED),
  },
  'GET /api/v1/internal/announcements/{shortId}': {
    200: async (context) =>
      context.request.get(`${INTERNAL_ANNOUNCEMENTS}/${(await publishedAnnouncement(context)).shortId}`, {
        headers: internal(),
      }),
    404: ({ request }) => request.get(`${INTERNAL_ANNOUNCEMENTS}/UUUUUUUUUU`, { headers: internal() }),
    410: async (context) =>
      context.request.get(`${INTERNAL_ANNOUNCEMENTS}/${(await withdrawnAnnouncement(context)).shortId}`, {
        headers: internal(),
      }),
  },
  // The private log of a publisher (M2-21): 404 out of its organizations.
  'GET /api/v1/publisher/announcements': {
    200: async (context) =>
      context.request.get(PUBLISHER_ANNOUNCEMENTS, { headers: (await publishedAnnouncement(context)).user }),
    400: async (context) =>
      context.request.get(PUBLISHER_ANNOUNCEMENTS, {
        headers: (await linkedPublisher(context)).user,
        params: { limit: 0 },
      }),
    401: ({ request }) => request.get(PUBLISHER_ANNOUNCEMENTS),
    403: async (context) => context.request.get(PUBLISHER_ANNOUNCEMENTS, { headers: await nobody(context) }),
  },
  'GET /api/v1/publisher/announcements/{id}': {
    200: async (context) => {
      const { id, user } = await publishedAnnouncement(context);
      return context.request.get(`${PUBLISHER_ANNOUNCEMENTS}/${id}`, { headers: user });
    },
    400: async (context) =>
      context.request.get(`${PUBLISHER_ANNOUNCEMENTS}/not-a-uuid`, { headers: (await linkedPublisher(context)).user }),
    401: ({ request }) => request.get(`${PUBLISHER_ANNOUNCEMENTS}/${randomUUID()}`),
    403: async (context) =>
      context.request.get(`${PUBLISHER_ANNOUNCEMENTS}/${randomUUID()}`, { headers: await nobody(context) }),
    404: async (context) =>
      context.request.get(`${PUBLISHER_ANNOUNCEMENTS}/${randomUUID()}`, {
        headers: (await linkedPublisher(context)).user,
      }),
  },
  // The moderation of the team (M2-21).
  'GET /api/v1/admin/announcements': {
    200: async (context) => {
      await publishedAnnouncement(context);
      return context.request.get(ADMIN_ANNOUNCEMENTS, {
        headers: context.admin,
        params: { mosqueId: context.mosque.id, reviewed: 'false' },
      });
    },
    400: ({ request, admin }) => request.get(ADMIN_ANNOUNCEMENTS, { headers: admin, params: { limit: 0 } }),
    401: ({ request }) => request.get(ADMIN_ANNOUNCEMENTS),
    403: async (context) => context.request.get(ADMIN_ANNOUNCEMENTS, { headers: await nobody(context) }),
  },
  'GET /api/v1/admin/announcements/{id}': {
    200: async (context) =>
      context.request.get(`${ADMIN_ANNOUNCEMENTS}/${(await publishedAnnouncement(context)).id}`, {
        headers: context.admin,
      }),
    400: ({ request, admin }) => request.get(`${ADMIN_ANNOUNCEMENTS}/not-a-uuid`, { headers: admin }),
    401: ({ request }) => request.get(`${ADMIN_ANNOUNCEMENTS}/${randomUUID()}`),
    403: async (context) =>
      context.request.get(`${ADMIN_ANNOUNCEMENTS}/${randomUUID()}`, { headers: await nobody(context) }),
    404: ({ request, admin }) => request.get(`${ADMIN_ANNOUNCEMENTS}/${randomUUID()}`, { headers: admin }),
  },
  'POST /api/v1/admin/announcements/{id}/review': {
    200: async (context) =>
      context.request.post(`${ADMIN_ANNOUNCEMENTS}/${(await publishedAnnouncement(context)).id}/review`, {
        headers: context.admin,
      }),
    400: ({ request, admin }) => request.post(`${ADMIN_ANNOUNCEMENTS}/not-a-uuid/review`, { headers: admin }),
    401: ({ request }) => request.post(`${ADMIN_ANNOUNCEMENTS}/${randomUUID()}/review`),
    403: async (context) =>
      context.request.post(`${ADMIN_ANNOUNCEMENTS}/${randomUUID()}/review`, { headers: await nobody(context) }),
    404: ({ request, admin }) => request.post(`${ADMIN_ANNOUNCEMENTS}/${randomUUID()}/review`, { headers: admin }),
    409: async (context) =>
      context.request.post(`${ADMIN_ANNOUNCEMENTS}/${(await withdrawnAnnouncement(context)).id}/review`, {
        headers: context.admin,
      }),
  },
  // The reports, as the team decides them (M2-21): the reports are written in SQL, outside the global limit.
  'GET /api/v1/admin/reports': {
    200: async (context) => {
      await pendingReport(context);
      return context.request.get(ADMIN_REPORTS, { headers: context.admin, params: { status: 'PENDING' } });
    },
    400: ({ request, admin }) => request.get(ADMIN_REPORTS, { headers: admin, params: { limit: 0 } }),
    401: ({ request }) => request.get(ADMIN_REPORTS),
    403: async (context) => context.request.get(ADMIN_REPORTS, { headers: await nobody(context) }),
  },
  'POST /api/v1/admin/reports/{id}/decision': {
    200: async (context) =>
      context.request.post(`${ADMIN_REPORTS}/${await pendingReport(context)}/decision`, {
        headers: context.admin,
        data: { status: 'ACCEPTED' },
      }),
    400: async (context) =>
      context.request.post(`${ADMIN_REPORTS}/${await pendingReport(context)}/decision`, {
        headers: context.admin,
        data: { status: 'PENDING' },
      }),
    401: ({ request }) => request.post(`${ADMIN_REPORTS}/${randomUUID()}/decision`, { data: { status: 'ACCEPTED' } }),
    403: async (context) =>
      context.request.post(`${ADMIN_REPORTS}/${randomUUID()}/decision`, {
        headers: await nobody(context),
        data: { status: 'ACCEPTED' },
      }),
    404: ({ request, admin }) =>
      request.post(`${ADMIN_REPORTS}/${randomUUID()}/decision`, { headers: admin, data: { status: 'REJECTED' } }),
    409: async (context) => {
      const report = await pendingReport(context);
      const first = await context.request.post(`${ADMIN_REPORTS}/${report}/decision`, {
        headers: context.admin,
        data: { status: 'REJECTED' },
      });
      expect(first.status(), await first.text()).toBe(200);
      return context.request.post(`${ADMIN_REPORTS}/${report}/decision`, {
        headers: context.admin,
        data: { status: 'ACCEPTED' },
      });
    },
    413: ({ request, admin }) => {
      const body = oversized({ status: 'ACCEPTED' });
      return request.post(`${ADMIN_REPORTS}/${randomUUID()}/decision`, {
        ...body,
        headers: { ...body.headers, ...admin },
      });
    },
    415: ({ request, admin }) =>
      request.post(`${ADMIN_REPORTS}/${randomUUID()}/decision`, {
        data: 'status=ACCEPTED',
        headers: { 'content-type': 'text/plain', ...admin },
      }),
  },
  'DELETE /api/v1/admin/reports/{id}/comment': {
    204: async (context) =>
      context.request.delete(`${ADMIN_REPORTS}/${await pendingReport(context)}/comment`, { headers: context.admin }),
    400: ({ request, admin }) => request.delete(`${ADMIN_REPORTS}/not-a-uuid/comment`, { headers: admin }),
    401: ({ request }) => request.delete(`${ADMIN_REPORTS}/${randomUUID()}/comment`),
    403: async (context) =>
      context.request.delete(`${ADMIN_REPORTS}/${randomUUID()}/comment`, { headers: await nobody(context) }),
    404: ({ request, admin }) => request.delete(`${ADMIN_REPORTS}/${randomUUID()}/comment`, { headers: admin }),
  },
  // The internal notifications (M2-21): the team's, and those of the organizations of a publisher.
  'GET /api/v1/admin/notifications': {
    200: async (context) => {
      await notifiedWithdrawal(context);
      return context.request.get(ADMIN_NOTIFICATIONS, { headers: context.admin, params: { unread: 'true' } });
    },
    400: ({ request, admin }) => request.get(ADMIN_NOTIFICATIONS, { headers: admin, params: { limit: 0 } }),
    401: ({ request }) => request.get(ADMIN_NOTIFICATIONS),
    403: async (context) => context.request.get(ADMIN_NOTIFICATIONS, { headers: await nobody(context) }),
  },
  'POST /api/v1/admin/notifications/{id}/read': {
    204: async (context) =>
      context.request.post(`${ADMIN_NOTIFICATIONS}/${(await notifiedWithdrawal(context)).team}/read`, {
        headers: context.admin,
      }),
    400: ({ request, admin }) => request.post(`${ADMIN_NOTIFICATIONS}/not-a-uuid/read`, { headers: admin }),
    401: ({ request }) => request.post(`${ADMIN_NOTIFICATIONS}/${randomUUID()}/read`),
    403: async (context) =>
      context.request.post(`${ADMIN_NOTIFICATIONS}/${randomUUID()}/read`, { headers: await nobody(context) }),
    // A notification of an organization is not the team's.
    404: async (context) =>
      context.request.post(`${ADMIN_NOTIFICATIONS}/${(await notifiedWithdrawal(context)).organization}/read`, {
        headers: context.admin,
      }),
  },
  'GET /api/v1/publisher/notifications': {
    200: async (context) =>
      context.request.get(PUBLISHER_NOTIFICATIONS, { headers: (await notifiedWithdrawal(context)).user }),
    400: async (context) =>
      context.request.get(PUBLISHER_NOTIFICATIONS, {
        headers: (await linkedPublisher(context)).user,
        params: { unread: 'maybe' },
      }),
    401: ({ request }) => request.get(PUBLISHER_NOTIFICATIONS),
    403: async (context) => context.request.get(PUBLISHER_NOTIFICATIONS, { headers: await nobody(context) }),
  },
  'POST /api/v1/publisher/notifications/{id}/read': {
    204: async (context) => {
      const { user, organization } = await notifiedWithdrawal(context);
      return context.request.post(`${PUBLISHER_NOTIFICATIONS}/${organization}/read`, { headers: user });
    },
    400: async (context) =>
      context.request.post(`${PUBLISHER_NOTIFICATIONS}/not-a-uuid/read`, {
        headers: (await linkedPublisher(context)).user,
      }),
    401: ({ request }) => request.post(`${PUBLISHER_NOTIFICATIONS}/${randomUUID()}/read`),
    403: async (context) =>
      context.request.post(`${PUBLISHER_NOTIFICATIONS}/${randomUUID()}/read`, { headers: await nobody(context) }),
    // A notification of the team is not an organization's.
    404: async (context) => {
      const { user, team } = await notifiedWithdrawal(context);
      return context.request.post(`${PUBLISHER_NOTIFICATIONS}/${team}/read`, { headers: user });
    },
  },
};

/** Documented responses deliberately not triggered here, with the test that covers them instead. */
const coveredElsewhere: Record<string, Record<string, string>> = {
  // The global limit (60 requests a minute) is shared by the whole run: it is spent once every other test is done.
  'POST /api/v1/reports': { 429: 'tests/last/report-limit.spec.ts, 429 once the global limit is spent' },
  // 503 needs Google's keys to be unreachable with nothing cached: stopping the key server would break the other tests.
  ...Object.fromEntries(
    Object.keys(recipes)
      .filter((key) => /^[A-Z]+ \/api\/v1\/(me|publisher|admin)(\/|$)/.test(key))
      .map((key) => [
        key,
        { 503: 'backend BearerTokenFailureHandlerTest and GoogleX509JwkSourceTest (503 with Retry-After)' },
      ]),
  ),
};

/** The content paths: read only, written by the import and, later, the back office under /api/v1/admin/. */
const CONTENT_PATHS = /^\/api\/v1\/(checklists|cemeteries|organizations|communes)(\/|$)/;

function operation(document: OpenApiDocument, key: string): Operation {
  const found = operationsOf(document).find((documented) => documented.key === key)?.operation;
  if (found === undefined) throw new Error(`${key} is not documented`);
  return found;
}

interface Parameter {
  name: string;
  in: string;
  required?: boolean;
  schema?: { type?: string; enum?: string[]; items?: { enum?: string[] }; $ref?: string };
}

/** A parameter's schema, its reference followed. */
function parameterEnum(document: OpenApiDocument, parameter: Parameter | undefined): string[] | undefined {
  const schema = parameter?.schema;
  const name = schema?.$ref?.replace('#/components/schemas/', '');
  const resolved = name === undefined ? schema : (document.components.schemas?.[name] as Parameter['schema']);
  return resolved?.enum ?? resolved?.items?.enum;
}

test.describe('OpenAPI contract (/v3/api-docs)', () => {
  test('documents exactly the operations this check exercises', async ({ request }) => {
    const documented = operationsOf(await fetchOpenApi(request)).map((documentedOperation) => documentedOperation.key);

    expect(documented.sort(), 'each documented operation needs a recipe in contract.spec.ts').toEqual(
      Object.keys(recipes).sort(),
    );
  });

  // The driven clock of the e2e stack (GET and PUT /api/v1/internal/test-clock, M2-20 spec, section 8) is @Hidden: it
  // exists in the e2e environment only and gets no recipe. A PUT sets the offset, then runs one pass of the hourly job
  // synchronously and answers { now, offsetSeconds, pass: { <counters>, skipped, failedSteps } } (M2-23 spec, section 2).
  // Its behaviour is checked by the backend's TestClockTests and TestClockRouteTests, its guard below, and it is used by
  // the time scenarios of M2-23. No accepted PUT here: a pass would purge rows during the other projects.
  test('hides the driven clock of the e2e stack', async ({ request }) => {
    const paths = operationsOf(await fetchOpenApi(request)).map((documentedOperation) => documentedOperation.path);

    expect(paths).not.toContain(TEST_CLOCK);
  });

  // Privacy review of the sprint 3 specs, P5: an internal route, guarded by the internal token like the documented ones.
  // The PUTs set the offset it already has (0): refused, they must move nothing anyway.
  test('guards the driven clock with the internal token: without it, the 404 of an unknown route', async ({
    request,
    users,
  }) => {
    const firebase = bearer(await users.token());
    const unknown = await request.get('/api/v1/no-such-route', { headers: firebase });
    const reference = { ...((await unknown.json()) as Record<string, unknown>), instance: TEST_CLOCK };
    const wrong = { 'x-janaza-internal-token': `${internalToken()}x` };
    const refused: [string, () => Promise<APIResponse>][] = [
      ['GET without the internal token', () => request.get(TEST_CLOCK)],
      ['GET with a wrong internal token', () => request.get(TEST_CLOCK, { headers: wrong })],
      ['GET with a Firebase ID token only', () => request.get(TEST_CLOCK, { headers: firebase })],
      ['PUT without the internal token', () => request.put(TEST_CLOCK, { data: { offsetSeconds: 0 } })],
      [
        'PUT with a wrong internal token',
        () => request.put(TEST_CLOCK, { headers: wrong, data: { offsetSeconds: 0 } }),
      ],
    ];

    for (const [name, send] of refused) {
      await test.step(name, async () => {
        const response = await send();

        expect(response.status(), await response.text()).toBe(404);
        expect(response.headers()['content-type']).toBe(unknown.headers()['content-type']);
        expect(response.headers()['www-authenticate']).toBeUndefined();
        expect(response.headers()).toMatchObject(NO_STORE);
        expect(await response.json()).toEqual(reference);
      });
    }

    const read = await request.get(TEST_CLOCK, { headers: internal() });
    expect(read.status(), await read.text()).toBe(200);
    expect(Object.keys((await read.json()) as object).sort()).toEqual(['now', 'offsetSeconds']);
  });

  test('documents no security requirement on the public operations', async ({ request }) => {
    const document = await fetchOpenApi(request);

    // M2-15: the account, the publisher portal and the back office need the Firebase ID token; M2-19: the internal
    // operations need the internal token of the public pages.
    const publicOperations = operationsOf(document).filter(
      ({ path }) => !/^\/api\/v1\/(me|publisher|admin|internal)(\/|$)/.test(path),
    );

    for (const { key, operation: documented } of publicOperations) {
      expect(documented.security ?? document.security ?? [], key).toEqual([]);
    }
    for (const { key, operation: documented } of operationsOf(document).filter(({ path }) =>
      path.startsWith('/api/v1/internal/'),
    )) {
      expect(documented.security, key).toEqual([{ internalToken: [] }]);
    }
  });

  // ADR 0006, point 7; M2-12 spec, section 7.
  test('documents the content paths as read only, each GET with a 304 and the ETag of its 200', async ({ request }) => {
    const content = operationsOf(await fetchOpenApi(request)).filter(({ path }) => CONTENT_PATHS.test(path));
    expect(content.length).toBeGreaterThan(0);

    for (const { key, method, operation: documented } of content) {
      expect(method, `${key}: no write operation on the content`).toBe('get');
      expect(Object.keys(documented.responses), key).toContain('304');
      const ok = documented.responses['200'] as { headers?: Record<string, unknown> } | undefined;
      expect(Object.keys(ok?.headers ?? {}), `${key}: headers of 200`).toEqual(
        expect.arrayContaining(['ETag', 'Cache-Control']),
      );
    }
  });

  test('documents lang as required, with its four values, on each content operation that serves texts', async ({
    request,
  }) => {
    const document = await fetchOpenApi(request);

    const withTexts = operationsOf(document).filter(
      ({ path }) => CONTENT_PATHS.test(path) && path !== '/api/v1/communes',
    );
    expect(withTexts).toHaveLength(5);

    for (const { key, operation: documented } of withTexts) {
      const lang = ((documented as { parameters?: Parameter[] }).parameters ?? []).find(
        (parameter) => parameter.name === 'lang' && parameter.in === 'query',
      );
      expect(lang?.required, `${key}: lang is required`).toBe(true);
      expect(parameterEnum(document, lang)?.sort(), `${key}: values of lang`).toEqual(['AR', 'FR', 'NL', 'TR']);
    }
  });

  test('documents the report body as closed, and warns against personal data in the comment (M2-14)', async ({
    request,
  }) => {
    const document = await fetchOpenApi(request);
    const schemaRef = (
      operation(document, 'POST /api/v1/reports').requestBody?.content?.['application/json']?.schema as {
        $ref?: string;
      }
    ).$ref;
    const body = document.components.schemas?.[schemaRef?.replace('#/components/schemas/', '') ?? ''] as {
      additionalProperties?: unknown;
      properties?: Record<string, { description?: string; maxLength?: number }>;
    };

    expect(body.additionalProperties).toBe(false);
    expect(body.properties?.comment?.description).toContain('Do not include personal data');
    expect(body.properties?.comment?.maxLength).toBe(500);
  });

  for (const [key, recipe] of Object.entries(recipes)) {
    test(`${key} answers each documented response as documented`, async ({
      request,
      directory,
      checklists,
      users,
      db,
      portal,
    }) => {
      const document = await fetchOpenApi(request);
      const responses = operation(document, key).responses;
      expect(Object.keys(responses).sort(), `documented responses of ${key}`).toEqual(
        [...Object.keys(recipe), ...Object.keys(coveredElsewhere[key] ?? {})].sort(),
      );
      const validate = schemaValidator(document);

      // Entries whose optional fields have values, and others whose nullable fields are null.
      const manager = await directory.organization({ type: 'INTERCOMMUNALE', label: 'Intercommunale Fictive' });
      const organization = await directory.organization({
        type: 'CONSULATE',
        label: 'Consulat Fictif',
        country: 'MA',
        phones: [{ number: '+3220000007', label: 'EMERGENCY', always_open: true }],
        onCall: true,
        details: {
          note: localized('Une note fictive', { nl: reviewed('Een fictieve notitie') }),
          jurisdiction: { text: localized('Une compétence fictive'), sources: [E2E_SOURCE], verified_at: daysAgo(1) },
          documents: {
            items: [{ role: 'RECEIVE', text: localized('Un document fictif') }],
            sources: [E2E_SOURCE],
            verified_at: daysAgo(200),
            to_verify: { ask: { kind: 'CONSULATE' } },
          },
        },
      });
      const mosque = await directory.organization({ type: 'MOSQUE', label: 'Mosquée Fictive', washingRoom: null });
      const cemetery = await directory.cemetery({
        manager,
        label: 'Cimetière Fictif',
        residents: 'RESIDENTS_ONLY',
        residentCommunes: ['21001'],
        concessionBodies: 3,
        concessionYears: [30],
        places: { available: 12, sources: [E2E_SOURCE], verifiedAt: daysAgo(3) },
        note: localized('Une note fictive'),
      });
      await directory.cemetery({
        manager,
        label: 'Cimetière Fictif Prévu',
        status: 'PLANNED',
        location: null,
        address: null,
      });
      await comparedChecklists(checklists);
      const adminUid = users.uid();
      await makeAdmin(db, adminUid);
      const admin = bearer(await signIdToken(adminUid));
      const context: Context = { request, directory, organization, cemetery, users, db, mosque, admin, portal };

      for (const [status, call] of Object.entries(recipe)) {
        const documented = responses[status];

        await test.step(`${status} ${documented?.description ?? ''}`, async () => {
          const [mediaType, content] = Object.entries(documented?.content ?? {})[0] ?? [];

          const response = await call(context);

          expect(response.status(), await response.text()).toBe(Number(status));
          expect(response.headers()['content-type']).toBe(mediaType);
          await expectDocumentedBody(response, content, validate);
        });
      }
    });
  }
});

import { createHash, randomBytes, randomInt } from 'node:crypto';

import { type APIRequestContext, type APIResponse, expect } from '@playwright/test';
import type { Pool } from 'pg';

import { type Page, type QueryParams } from './api';
import type { Sandbox } from './directory';
import { internalHeaders } from './env';
import { CONSENT_TEXT_VERSION, PUBLIC_BASE_URL, type PublishedAnnouncement } from './publishers';
import { REPORTS } from './report-budget';

// The read side of the announcements (M2-21) and the routes of the changes and withdrawals (M2-18, M2-19): the public
// feed, the internal page that the public pages (Astro) read with the internal token, the family's withdrawal link, the
// reports on an announcement and the internal notifications. Shared by the api and time projects.

export const FEED = '/api/v1/announcements';
export const INTERNAL_ANNOUNCEMENTS = '/api/v1/internal/announcements';
export const INTERNAL_WITHDRAWALS = '/api/v1/internal/withdrawals';
export const INTERNAL_PREVIEW = `${INTERNAL_WITHDRAWALS}/preview`;
export const ADMIN_ANNOUNCEMENTS = '/api/v1/admin/announcements';
export const ADMIN_REPORTS = '/api/v1/admin/reports';
export const ADMIN_NOTIFICATIONS = '/api/v1/admin/notifications';
export const PUBLISHER_NOTIFICATIONS = '/api/v1/publisher/notifications';

/** The consent box ticked, with the version of its text the API knows (C1, R18). */
export const CONSENT = { consentName: true, consentTextVersion: CONSENT_TEXT_VERSION };

/** The Cache-Control of every answer that carries an announcement (ADR 0004, point 11). */
export const NO_STORE_CACHE_CONTROL = 'no-cache, no-store, max-age=0, must-revalidate';

const WITHDRAWAL_URL = new RegExp(`^${PUBLIC_BASE_URL}/retrait/([A-Za-z0-9_-]{22})$`);

/** The token of the family's withdrawal link (C6), read in withdrawalUrl. */
export function withdrawalToken(published: { withdrawalUrl: string }): string {
  const token = WITHDRAWAL_URL.exec(published.withdrawalUrl)?.[1];
  expect(token, `withdrawalUrl ${published.withdrawalUrl}`).toBeDefined();
  return token ?? '';
}

/** The view of the page /{shortId} (M2-21 spec, section 4): what Astro shows. */
export interface PageView {
  deceasedName: string | null;
  gender: 'MALE' | 'FEMALE';
  mosque: { id: string; name: string; address: string; location: { lat: number; lon: number } };
  prayerDate: string;
  prayer: string;
  estimatedTime: string | null;
  burial: { kind: string; cemetery: { key: string; name: string } | null; country: string | null };
  ceremonyLanguage: string | null;
  nameVisibleUntil: string;
  expiresAt: string;
  corrected: boolean;
}

/** Exactly the properties of the page view: no id, no short id, no publisher (M2-21 spec, section 4; P1). */
export const PAGE_KEYS = [
  'burial',
  'ceremonyLanguage',
  'corrected',
  'deceasedName',
  'estimatedTime',
  'expiresAt',
  'gender',
  'mosque',
  'nameVisibleUntil',
  'prayer',
  'prayerDate',
];

/** An item of the public feed (M2-21 spec, section 3). */
export interface FeedItem {
  gender: 'MALE' | 'FEMALE';
  mosque: {
    id: string;
    name: string;
    address: string;
    commune: { nisCode: string; nameFr: string; nameNl: string | null } | null;
    location: { lat: number; lon: number };
  };
  prayerDate: string;
  prayer: string;
  estimatedTime: string | null;
  expiresAt: string;
  distanceM: number | null;
}

/** Exactly the properties of a feed item: never a name, a short id, an id or a time of creation (C3, N5, P1). */
export const FEED_ITEM_KEYS = ['distanceM', 'estimatedTime', 'expiresAt', 'gender', 'mosque', 'prayer', 'prayerDate'];

/** The order of the prayers of a day, as the feed sorts them. */
export const PRAYER_ORDER = ['FAJR', 'DHUHR', 'JUMUA', 'ASR', 'MAGHRIB', 'ISHA'];

/** GET the internal page of an announcement, with the internal token unless `headers` replaces it. */
export function internalPage(
  request: APIRequestContext,
  shortId: string,
  headers: Record<string, string> = internalHeaders(),
): Promise<APIResponse> {
  return request.get(`${INTERNAL_ANNOUNCEMENTS}/${shortId}`, { headers });
}

/** The internal page of a published, live announcement: 200, never cached. */
export async function pageView(request: APIRequestContext, shortId: string): Promise<PageView> {
  const response = await internalPage(request, shortId);
  expect(response.status(), await response.text()).toBe(200);
  expect(response.headers()['cache-control']).toBe(NO_STORE_CACHE_CONTROL);
  const page = (await response.json()) as PageView;
  expect(Object.keys(page).sort(), 'the page has no id, no short id and no publisher').toEqual(PAGE_KEYS);
  return page;
}

/** The 404 of an internal page, without `instance`: the same for every announcement the page does not show. */
export async function pageNotFound(request: APIRequestContext, shortId: string, headers?: Record<string, string>) {
  const response = await internalPage(request, shortId, headers);
  expect(response.status(), await response.text()).toBe(404);
  expect(response.headers()['content-type']).toBe('application/problem+json');
  expect(response.headers()['www-authenticate']).toBeUndefined();
  const { instance, ...problem } = (await response.json()) as Record<string, unknown>;
  expect(instance).toBe(`${INTERNAL_ANNOUNCEMENTS}/${shortId}`);
  return problem;
}

/** The problem of every internal page that does not show an announcement, but for its `instance`. */
export const PAGE_NOT_FOUND = {
  type: '/problems/not-found',
  title: 'Not found',
  status: 404,
  detail: 'No resource exists at this URL',
};

/** The 410 of the internal page of an announcement withdrawn before its end (M2-21 spec, section 4). */
export async function expectPageGone(request: APIRequestContext, shortId: string): Promise<void> {
  const response = await internalPage(request, shortId);
  expect(response.status(), await response.text()).toBe(410);
  expect(response.headers()['cache-control']).toBe(NO_STORE_CACHE_CONTROL);
  expect(await response.json()).toEqual({
    type: '/problems/gone',
    title: 'Gone',
    status: 410,
    detail: 'This announcement was withdrawn',
    instance: `${INTERNAL_ANNOUNCEMENTS}/${shortId}`,
  });
}

/** Sends a report on an announcement by its short id and expects 201: the report's id (M2-19, section 10). */
export async function reportAnnouncement(
  request: APIRequestContext,
  shortId: string,
  type: 'WITHDRAWAL_REQUEST' | 'NAME_WITHOUT_CONSENT' | 'FALSE_ANNOUNCEMENT' | 'WRONG_INFO',
  comment?: string,
): Promise<string> {
  const response = await request.post(REPORTS, {
    data: { announcementShortId: shortId, type, ...(comment === undefined ? {} : { comment }) },
  });
  expect(response.status(), await response.text()).toBe(201);
  return ((await response.json()) as { id: string }).id;
}

/** An internal notification as the database holds it (V11), and the whole row as JSON text. */
export interface NotificationRow {
  id: string;
  audience: 'TEAM' | 'ORGANIZATION';
  organization_id: string | null;
  kind: string;
  report_id: string | null;
  text: string;
}

/** The internal notifications of an announcement, team first, then by kind. */
export async function notificationRows(db: Pool, announcementId: string): Promise<NotificationRow[]> {
  const { rows } = await db.query<NotificationRow>(
    `select id, audience, organization_id, kind, report_id, row_to_json(n)::text as text
     from internal_notification n where announcement_id = $1 order by audience desc, kind, created_at`,
    [announcementId],
  );
  return rows;
}

/** The columns of internal_notification: identifiers, a kind and timestamps, never a free text (V11). */
export const NOTIFICATION_COLUMNS = [
  'announcement_id',
  'audience',
  'created_at',
  'id',
  'kind',
  'organization_id',
  'read_at',
  'report_id',
];

/** The query parameters of one search of the public feed. */
export type FeedSearch = Record<string, string | number>;

/**
 * The three kinds of search of the public feed, each finding the announcements of the worker's sandbox only: by its
 * commune, around its center, and by an organization (the mosque of the prayer or the publishing organization).
 */
export function feedSearches(sandbox: Sandbox, organizationId: string): FeedSearch[] {
  return [
    { commune: sandbox.communeNis },
    { lat: sandbox.center.lat, lon: sandbox.center.lon, radiusKm: 5 },
    { organizationId },
  ];
}

/** Everything the public feed answered to one search, page after page. */
export interface FeedTrace {
  items: FeedItem[];
  /** The body of each page, as received. */
  bodies: string[];
  /** The cursor of each page but the last. */
  cursors: string[];
}

/** Reads every page of a search of the public feed, `limit` items a page, checking each page's headers and keys. */
export async function readFeed(
  request: APIRequestContext,
  params: FeedSearch,
  { limit = 1, maxPages = 50 }: { limit?: number; maxPages?: number } = {},
): Promise<FeedTrace> {
  const trace: FeedTrace = { items: [], bodies: [], cursors: [] };
  let cursor: string | null = null;
  do {
    const query: QueryParams = { ...params, limit, ...(cursor === null ? {} : { cursor }) };
    const response = await request.get(FEED, { params: query });
    const body = await response.text();
    expect(response.status(), body).toBe(200);
    expect(response.headers()['cache-control'], 'the feed is never cached (ADR 0004, point 11)').toBe(
      NO_STORE_CACHE_CONTROL,
    );
    expect(response.headers().etag).toBeUndefined();
    const page = JSON.parse(body) as Page<FeedItem>;
    for (const item of page.data) expect(Object.keys(item).sort()).toEqual(FEED_ITEM_KEYS);
    expect(page.pagination.nextCursor !== null).toBe(page.pagination.hasMore);
    trace.items.push(...page.data);
    trace.bodies.push(body);
    cursor = page.pagination.nextCursor;
    if (cursor !== null) trace.cursors.push(cursor);
  } while (cursor !== null && trace.bodies.length < maxPages);
  expect(cursor, `more than ${maxPages} pages`).toBeNull();
  return trace;
}

/** The bytes of a base64url cursor. */
export function decodedCursor(cursor: string): Buffer {
  return Buffer.from(cursor, 'base64url');
}

/**
 * Fails at the first trace of `texts` (names, short ids) or of an announcement `uuids` in what the public feed answered:
 * in the bodies, and in the cursors decoded from base64url, as text or as the 16 bytes of the UUID (P1).
 */
export function expectNoTrace(trace: FeedTrace, { texts = [], uuids = [] }: { texts?: string[]; uuids?: string[] }) {
  for (const body of trace.bodies) {
    for (const text of texts) expect(body, 'a page of the public feed').not.toContain(text);
    for (const uuid of uuids) expect(body.toLowerCase(), 'a page of the public feed').not.toContain(uuid.toLowerCase());
  }
  for (const cursor of trace.cursors) {
    const bytes = decodedCursor(cursor);
    const asText = bytes.toString('latin1');
    for (const text of texts) expect(asText, 'a decoded cursor of the public feed').not.toContain(text);
    for (const uuid of uuids) {
      const hex = uuid.replace(/-/g, '').toLowerCase();
      expect(asText.toLowerCase(), 'a decoded cursor, as text').not.toContain(uuid.toLowerCase());
      expect(asText.toLowerCase(), 'a decoded cursor, as hexadecimal text').not.toContain(hex);
      expect(bytes.indexOf(Buffer.from(hex, 'hex')), 'a decoded cursor, as the 16 bytes of the UUID').toBe(-1);
    }
  }
}

const BASE62 = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz';

/** A short id that no announcement holds, most likely: 10 random base62 characters. */
export function randomShortId(): string {
  return Array.from({ length: 10 }, () => BASE62.charAt(randomInt(BASE62.length))).join('');
}

/**
 * The states of an announcement that the API cannot reach without moving the clock, written in SQL as the transitions
 * would (M2-16 to M2-20): a draft, a published prayer of yesterday (still live until J+7), an expired and purged row.
 */
export type SqlState = 'DRAFT' | 'PUBLISHED_YESTERDAY' | 'EXPIRED';

/** An announcement of `mosqueId`, published by the mosque, in the state `state`, inserted in SQL: its id and short id. */
export async function insertAnnouncement(
  db: Pool,
  mosqueId: string,
  state: SqlState,
): Promise<{ id: string; shortId: string }> {
  const shortId = randomShortId();
  const tokenHash = createHash('sha256').update(randomBytes(16)).digest('hex');
  const [ago, prayerAfterCreation] = { DRAFT: ['0', 1], PUBLISHED_YESTERDAY: ['1 day', 0], EXPIRED: ['9 days', 1] }[
    state
  ] as [string, number];
  const { rows } = await db.query<{ id: string }>(
    `with created as (select now() - $3::interval as at)
     insert into announcement (short_id, organization_id, organization_type, mosque_id, created_at, prayer_date, prayer,
       burial_kind, gender, status, published_at, withdrawal_token_hash, purged_at)
     select $1, $2, 'MOSQUE', $2, at, (at at time zone 'Europe/Brussels')::date + $4::int, 'DHUHR', 'UNKNOWN',
       case when $5 = 'EXPIRED' then null else 'MALE' end,
       case $5 when 'DRAFT' then 'DRAFT' when 'EXPIRED' then 'EXPIRED' else 'PUBLISHED' end,
       case when $5 = 'DRAFT' then null else at end,
       case when $5 = 'PUBLISHED_YESTERDAY' then $6 end,
       case when $5 = 'EXPIRED' then now() end
     from created
     returning id`,
    [shortId, mosqueId, ago, prayerAfterCreation, state, tokenHash],
  );
  const id = rows[0]?.id;
  if (id === undefined) throw new Error('insert into announcement returned no id');
  return { id, shortId };
}

/** The ids of what a published announcement answers: its UUID and its short id. */
export function idsOf(published: PublishedAnnouncement): { id: string; shortId: string } {
  return { id: published.announcement.id, shortId: published.announcement.shortId };
}

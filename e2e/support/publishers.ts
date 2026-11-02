import { createHash, randomBytes, randomInt } from 'node:crypto';

import { type APIRequestContext, type APIResponse, expect } from '@playwright/test';
import type { Pool } from 'pg';

import { bearer, ME } from './auth';
import { drivenNow } from './clock';
import { DECEASED_NAME_MARKER, E2E_UID_PREFIX, makeAdmin } from './db';
import type { Directory, SeededOrganization } from './directory';
import { signIdToken } from './firebase';
import { INVITATION } from './invitation-budget';
import { addDays, todayInBrussels } from './time';

// Accounts, publishers and announcements of the publisher portal (M2-15, M2-16, M2-17). Every name the tests send is
// manifestly fictitious: reference persons and deceased names start with "Fictif" (infra/ci/check-fictitious-names.sh),
// reference phones with +3200, which no Belgian number can (privacy review of the sprint 3 specs, P2 and P14). The e2e
// workflow fails when one of them shows up in the logs of a container.

export { INVITATION };
export const ADMIN_PUBLISHERS = '/api/v1/admin/publishers';
export const PUBLISHER_ANNOUNCEMENTS = '/api/v1/publisher/announcements';
export const TEST_ANNOUNCEMENTS = `${PUBLISHER_ANNOUNCEMENTS}/test`;

/** The version of the text of the consent box that the API knows (ConsentText.CURRENT_VERSION, M2-17 spec, section 5.1). */
export const CONSENT_TEXT_VERSION = '2026-10-28';

/** The public base URL of the e2e stack (JANAZA_PUBLIC_BASE_URL of infra/.env.example and compose.e2e.yaml). */
export const PUBLIC_BASE_URL = 'http://localhost:4321';

/** An invitation code as the API shows it: 12 characters of Crockford's base 32, in three groups (M2-15, section 2.1). */
export const INVITATION_CODE = /^[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$/;

const CROCKFORD = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';

/** A well-formed invitation code that no publisher holds: 12 random characters of Crockford's alphabet. */
export function unknownInvitationCode(): string {
  const characters = Array.from({ length: 12 }, () => CROCKFORD.charAt(randomInt(CROCKFORD.length))).join('');
  return `${characters.slice(0, 4)}-${characters.slice(4, 8)}-${characters.slice(8)}`;
}

/** The message of every invitation code that cannot be used, whatever the reason (M2-15, section 5.2). */
export const INVALID_CODE = { parameter: 'code', message: 'invalid or expired invitation code' };

/** The detail of every 403 of a missing role (M2-15, section 4.3): it never says which role is missing. */
export const FORBIDDEN_DETAIL = 'Your account does not have access to this resource';

/** Every phone of a reference person the tests write starts with this: +32 then 0, impossible in Belgium. */
export const TEST_PHONE_PREFIX = '+3200';

/** A new phone of a reference person: +3200 and 7 random digits (E.164). */
export function testPhone(): string {
  return `${TEST_PHONE_PREFIX}${String(randomInt(10_000_000)).padStart(7, '0')}`;
}

/** `count` random lower-case ASCII letters: no digit, which a deceased name refuses. */
export function randomLetters(count: number): string {
  return Array.from(randomBytes(count), (byte) => String.fromCharCode(97 + (byte % 26))).join('');
}

/** A new fictitious name: "Fictif " and a capitalised word of random letters, unique per call. */
export function fictitiousName(): string {
  const word = randomLetters(10);
  return `${DECEASED_NAME_MARKER}${word.charAt(0).toUpperCase()}${word.slice(1)}`;
}

/** A new fictitious reference person ("Fictif Référent ..."). */
export function referenceName(): string {
  return `${DECEASED_NAME_MARKER}Référent ${randomLetters(8)}`;
}

export function sha256Hex(text: string): string {
  return createHash('sha256').update(text, 'utf8').digest('hex');
}

/** The instant of midnight in Brussels at the start of `date` ("yyyy-mm-dd"), ISO-8601 in UTC, as the API writes it. */
export function brusselsMidnight(date: string): string {
  const [year, month, day] = date.split('-').map(Number) as [number, number, number];
  const wallClock = new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Europe/Brussels',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  });
  // Brussels is one hour ahead of UTC in winter, two in summer: midnight is the candidate that reads 00:00 there.
  for (const offsetHours of [1, 2]) {
    const candidate = new Date(Date.UTC(year, month - 1, day) - offsetHours * 3_600_000);
    if (wallClock.format(candidate) === `${date}, 00:00`) return candidate.toISOString().replace('.000Z', 'Z');
  }
  throw new Error(`No midnight in Brussels found on ${date}`);
}

/** The day of the week of a date ("yyyy-mm-dd"): 0 for Sunday, 5 for Friday. */
export function dayOfWeek(date: string): number {
  return new Date(`${date}T12:00:00Z`).getUTCDay();
}

/** The first Friday on or after `date`: within the 10-day window when `date` is today. */
export function fridayOnOrAfter(date: string): string {
  return addDays(date, (5 - dayOfWeek(date) + 7) % 7);
}

export type OrganizationType = 'MOSQUE' | 'FUNERAL_HOME';

export interface OrganizationRef {
  id: string;
  type: OrganizationType;
  name: string;
}

/** An organization of the account, on GET /api/v1/me (AccountPublisher). */
export interface AccountPublisher {
  id: string;
  organization: OrganizationRef;
  referenceName: string;
  referencePhone: string;
  testAnnouncementAt: string | null;
  trustedAt: string | null;
  expiresAt: string;
}

export interface AccountView {
  id: string;
  language: string;
  isAdmin: boolean;
  publishers: AccountPublisher[];
  createdAt: string;
  lastActiveOn: string;
}

export type PublisherStatus =
  'INVITED' | 'INVITATION_EXPIRED' | 'ACTIVE' | 'TRUSTED' | 'REVOKED' | 'VERIFICATION_EXPIRED' | 'UNLINKED' | 'PURGED';

export interface AdminPublisherView {
  id: string;
  organization: OrganizationRef;
  status: PublisherStatus;
  linked: boolean;
  referenceName: string | null;
  referencePhone: string | null;
  verificationMethod: string;
  verificationKind: string;
  verificationNumber: string;
  verifiedAt: string;
  verifiedBy: string | null;
  invitationExpiresAt: string | null;
  testAnnouncementAt: string | null;
  trustedAt: string | null;
  expiresAt: string;
  revokedAt: string | null;
  purgedAt: string | null;
  createdAt: string;
}

export interface PublisherCreated {
  publisher: AdminPublisherView;
  invitationCode: string;
  invitationExpiresAt: string;
}

export interface BurialView {
  kind: 'UNKNOWN' | 'CEMETERY' | 'REPATRIATION';
  cemetery: { key: string; name: string } | null;
  country: string | null;
}

export interface PublisherAnnouncementView {
  id: string;
  shortId: string;
  status: string;
  organization: OrganizationRef;
  mosque: { id: string; name: string; address: string };
  prayerDate: string;
  prayer: string;
  estimatedTime: string | null;
  gender: string | null;
  burial: BurialView;
  ceremonyLanguage: string | null;
  consentName: boolean;
  deceasedName: string | null;
  nameVisibleUntil: string;
  expiresAt: string;
  createdAt: string;
  publishedAt: string | null;
  correctedAt: string | null;
  reviewedAt: string | null;
  withdrawnAt: string | null;
  withdrawnBy: string | null;
}

export interface PublishedAnnouncement {
  announcement: PublisherAnnouncementView;
  publicUrl: string;
  withdrawalUrl: string;
}

export interface TestAnnouncement {
  testAnnouncementAt: string;
  page: Record<string, unknown> & { deceasedName: string | null };
  notification: Record<string, unknown>;
}

/** The body of a new publisher, with manifestly fictitious values (P14); `overrides` replaces or adds properties. */
export function publisherBody(
  organizationId: string,
  overrides: Record<string, unknown> = {},
): Record<string, unknown> {
  return {
    organizationId,
    referenceName: referenceName(),
    referencePhone: testPhone(),
    verificationMethod: 'PHONE_CALL',
    verificationKind: 'BCE',
    verificationNumber: '0000000000',
    ...overrides,
  };
}

/**
 * An anonymous announcement for tomorrow's Dhuhr at `mosqueId`, published by `organizationId` (the mosque itself by
 * default): tomorrow is within the window whatever side of midnight in Brussels the backend reads its clock on.
 */
export function announcementBody(
  mosqueId: string,
  overrides: Record<string, unknown> = {},
  organizationId = mosqueId,
): Record<string, unknown> {
  return {
    organizationId,
    mosqueId,
    prayerDate: addDays(todayInBrussels(), 1),
    prayer: 'DHUHR',
    gender: 'MALE',
    burial: { kind: 'UNKNOWN' },
    ...overrides,
  };
}

/** A test user signed in: its Firebase UID and the Authorization header of a token valid for an hour. */
export interface SignedIn {
  uid: string;
  headers: Record<string, string>;
}

/** A publisher row linked to a user in SQL (seedPublisher). */
export interface SeededPublisher extends SignedIn {
  id: string;
  accountId: string;
  referenceName: string;
  referencePhone: string;
}

/** The publisher portal of one test: its users, admins and publishers, deleted with the test's users and directory. */
export class Portal {
  constructor(
    private readonly request: APIRequestContext,
    private readonly db: Pool,
    private readonly users: { uid: () => string },
    private readonly directory: Directory,
  ) {}

  /** A new user without any role, signed in at the driven time (support/clock.ts): the real time outside the time project. */
  async user(): Promise<SignedIn> {
    const uid = this.users.uid();
    return { uid, headers: bearer(await signIdToken(uid, { now: drivenNow() })) };
  }

  /** A new admin of the team: is_admin set in SQL (support/db.ts, makeAdmin), the only way the tests can. */
  async admin(): Promise<SignedIn> {
    const user = await this.user();
    await makeAdmin(this.db, user.uid);
    return user;
  }

  /** A mosque of the test's sandbox ("E2E Mosquée Fictive ..."). */
  mosque(label = `Mosquée Fictive ${randomLetters(6)}`, withdrawn = false): Promise<SeededOrganization> {
    return this.directory.organization({ type: 'MOSQUE', label, withdrawn });
  }

  /** A funeral home of the test's sandbox. */
  funeralHome(label = `Pompes Funèbres Fictives ${randomLetters(6)}`): Promise<SeededOrganization> {
    return this.directory.organization({ type: 'FUNERAL_HOME', label });
  }

  /** The account of `user`, as GET /api/v1/me answers it. */
  async me(user: SignedIn): Promise<AccountView> {
    const response = await this.request.get(ME, { headers: user.headers });
    expect(response.status(), await response.text()).toBe(200);
    return (await response.json()) as AccountView;
  }

  /** A publisher created by `admin` after the verification call (D2), with its invitation code. */
  async createPublisher(
    admin: SignedIn,
    organizationId: string,
    overrides: Record<string, unknown> = {},
  ): Promise<PublisherCreated> {
    const response = await this.request.post(ADMIN_PUBLISHERS, {
      headers: admin.headers,
      data: publisherBody(organizationId, overrides),
    });
    expect(response.status(), await response.text()).toBe(201);
    return (await response.json()) as PublisherCreated;
  }

  /** The admin view of a publisher. */
  async publisher(admin: SignedIn, id: string): Promise<AdminPublisherView> {
    const response = await this.request.get(`${ADMIN_PUBLISHERS}/${id}`, { headers: admin.headers });
    expect(response.status(), await response.text()).toBe(200);
    return (await response.json()) as AdminPublisherView;
  }

  /** `user` types an invitation code in the portal: one attempt of the rate limits (support/invitation-budget.ts). */
  redeem(user: SignedIn, code: unknown): Promise<APIResponse> {
    return this.request.post(INVITATION, { headers: user.headers, data: { code } });
  }

  /**
   * A publisher row of `organization` linked in SQL to a user (a new one by default), as if the user had typed the code:
   * for the tests that need a publisher but not the invitation, which spends the global limit of 30 attempts a minute.
   * `tested` sets test_announcement_at, `trusted` also trusted_at (E1), as the team's confirmation would.
   */
  async seedPublisher(
    organization: { id: string; type?: OrganizationType },
    { tested = false, trusted = false, user: given }: { tested?: boolean; trusted?: boolean; user?: SignedIn } = {},
  ): Promise<SeededPublisher> {
    const user = given ?? (await this.user());
    if (!user.uid.startsWith(E2E_UID_PREFIX))
      throw new Error(`A test user has a UID that starts with ${E2E_UID_PREFIX}`);
    const name = referenceName();
    const phone = testPhone();
    const { rows: accounts } = await this.db.query<{ id: string }>(
      `insert into account (firebase_uid, last_active_on, created_at, updated_at)
       values ($1, (now() at time zone 'Europe/Brussels')::date, now(), now())
       on conflict (firebase_uid) do update set updated_at = account.updated_at
       returning id`,
      [user.uid],
    );
    const accountId = accounts[0]?.id;
    if (accountId === undefined) throw new Error('insert into account returned no id');
    const { rows } = await this.db.query<{ id: string }>(
      `insert into publisher (organization_id, organization_type, account_id, reference_name, reference_phone,
         verification_method, verification_kind, verification_number, verified_at, test_announcement_at, trusted_at,
         expires_at, created_at)
       values ($1, $2, $3, $4, $5, 'PHONE_CALL', 'BCE', '0000000000', now(),
         case when $6::boolean then now() end, case when $7::boolean then now() end, now() + interval '12 months', now())
       returning id`,
      [organization.id, organization.type ?? 'MOSQUE', accountId, name, phone, tested || trusted, trusted],
    );
    const id = rows[0]?.id;
    if (id === undefined) throw new Error('insert into publisher returned no id');
    return { ...user, id, accountId, referenceName: name, referencePhone: phone };
  }

  /** Publishes `body` as `publisher` and expects 201: the answer. */
  async publish(publisher: SignedIn, body: Record<string, unknown>): Promise<PublishedAnnouncement> {
    const response = await this.request.post(PUBLISHER_ANNOUNCEMENTS, { headers: publisher.headers, data: body });
    expect(response.status(), await response.text()).toBe(201);
    return (await response.json()) as PublishedAnnouncement;
  }
}

/** The announcements of an organization or a mosque, in the database: what the tests check nothing was written to. */
export async function announcementCount(db: Pool, organizationId: string): Promise<number> {
  const { rows } = await db.query<{ count: number }>(
    'select count(*)::int as count from announcement where organization_id = $1 or mosque_id = $1',
    [organizationId],
  );
  return rows[0]?.count ?? 0;
}

export interface AuditRow {
  action: string;
  actor_kind: string;
  actor_id: string | null;
  target_kind: string;
  changed_fields: string[];
  /** The whole row as JSON text: what the tests search for a value that must never be there. */
  text: string;
}

/** The rows of audit_log about one target, oldest first. */
export async function auditRows(db: Pool, targetId: string): Promise<AuditRow[]> {
  const { rows } = await db.query<AuditRow>(
    `select action, actor_kind, actor_id, target_kind, changed_fields, row_to_json(audit_log)::text as text
     from audit_log where target_id = $1 order by occurred_at, id`,
    [targetId],
  );
  return rows;
}

/** A publisher row as the database holds it, and as JSON text. */
export async function publisherRow(
  db: Pool,
  id: string,
): Promise<Record<string, unknown> & { text: string; invitation_code_hash: string | null }> {
  const { rows } = await db.query<Record<string, unknown> & { text: string; invitation_code_hash: string | null }>(
    'select p.*, row_to_json(p)::text as text from publisher p where id = $1',
    [id],
  );
  const [row] = rows;
  if (!row) throw new Error('No publisher row with this id');
  return row;
}

/** An announcement row as the database holds it, and as JSON text. */
export async function announcementRow(db: Pool, id: string): Promise<Record<string, unknown> & { text: string }> {
  const { rows } = await db.query<Record<string, unknown> & { text: string }>(
    'select a.*, row_to_json(a)::text as text from announcement a where id = $1',
    [id],
  );
  const [row] = rows;
  if (!row) throw new Error('No announcement row with this id');
  return row;
}

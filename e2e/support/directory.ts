import { randomBytes } from 'node:crypto';

import type { Pool } from 'pg';

import { E2E_KEY_PREFIX, E2E_PREFIX, inTransaction } from './db';
import { addDays, todayInBrussels } from './time';

// Test data of the directory (M2-13): organizations and cemeteries inserted in SQL, as the back office (M2-27) and the
// content import (M2-12) will write them. Names start with "E2E ", content and cemetery keys with "e2e-"; the cleanup
// of support/db.ts relies on it.

export type Region = 'BRUSSELS' | 'FLANDERS' | 'WALLONIA';
export type OrganizationType = 'MOSQUE' | 'FUNERAL_HOME' | 'COMMUNE' | 'INTERCOMMUNALE' | 'CONSULATE';
export type PhoneLabel = 'MAIN' | 'CIVIL_REGISTRY' | 'CEMETERY' | 'JANAZA' | 'EMERGENCY' | 'CALL_CENTER';
export type Weekday = 'MO' | 'TU' | 'WE' | 'TH' | 'FR' | 'SA' | 'SU';

export interface GeoPoint {
  lat: number;
  lon: number;
}

/**
 * The data space of one Playwright worker, as in StageKamp (ADR 0001). Workers running at the same time have different
 * parallel indexes, and runs do not overlap (support/run-lock.ts), so sandboxes never overlap; real content never
 * enters them either:
 * - `communeNis` is a commune that does not exist (real REFNIS codes start at 1, these start at 0), in Wallonia, where
 *   the repository has no content (M2-13 spec, section 9). The worker's organizations and cemeteries are in it, so a
 *   search on this commune only finds the worker's rows;
 * - `center` is a point in the South Pacific, at least 200 km from the center of any other worker: a radius search
 *   (50 km at most) around it only finds the worker's rows.
 */
export interface Sandbox {
  communeNis: string;
  communeName: string;
  center: GeoPoint;
}

const SANDBOX_ROWS = 8;

export function sandboxFor(parallelIndex: number): Sandbox {
  return {
    communeNis: String(parallelIndex).padStart(5, '0'),
    communeName: `${E2E_PREFIX}Commune ${parallelIndex}`,
    center: {
      lat: -45 + 2 * (parallelIndex % SANDBOX_ROWS),
      lon: -125 + 3 * Math.floor(parallelIndex / SANDBOX_ROWS),
    },
  };
}

/** The point `km` kilometres due north of `from` (meridian arc on the WGS 84 ellipsoid, like PostGIS geography). */
export function pointNorthOf(from: GeoPoint, km: number): GeoPoint {
  const phi = (from.lat * Math.PI) / 180;
  const metersPerDegree = 111_132.92 - 559.82 * Math.cos(2 * phi) + 1.175 * Math.cos(4 * phi);
  return { lat: from.lat + (km * 1000) / metersPerDegree, lon: from.lon };
}

/** A coordinate written otherwise, as another client might: "50.8" as "50.80", "4" as "4.0". The same number. */
export function withTrailingZero(coordinate: number): string {
  const text = String(coordinate);
  return text.includes('.') ? `${text}0` : `${text}.0`;
}

/** A new content or cemetery key of the tests: "e2e-" and 12 hexadecimal digits. */
export function e2eKey(): string {
  return `${E2E_KEY_PREFIX}${randomBytes(6).toString('hex')}`;
}

/** A phone as the content schema stores it (snake_case, content/schema/common.schema.json#/$defs/phone). */
export interface StoredPhone {
  number: string;
  label: PhoneLabel;
  always_open?: true;
  hours?: { days: Weekday[]; opens: string; closes: string }[];
  time_zone?: string;
}

/** A source of a rule (N10), as in the YAML. */
export interface StoredSource {
  label: string;
  url?: string;
}

export const E2E_SOURCE: StoredSource = { label: 'Source fictive des tests E2E', url: 'https://www.example.org/e2e' };

/** A translation of a French text (ADR 0008), as in the YAML: only a `relu` one is ever served. */
export type StoredTranslation =
  | { status: 'a_traduire' }
  | { status: 'a_relire'; text: string; fr_hash: string }
  | { status: 'relu'; text: string; fr_hash: string; reviewed_by: string; reviewed_at: string };

/** A text in the four languages, as in the YAML; FR is the source. */
export interface StoredText {
  fr: string;
  nl: StoredTranslation;
  ar: StoredTranslation;
  tr: StoredTranslation;
}

const TO_TRANSLATE: StoredTranslation = { status: 'a_traduire' };

/** A reviewed translation: served in its language. */
export function reviewed(text: string): StoredTranslation {
  return {
    status: 'relu',
    text,
    fr_hash: '0123456789abcdef',
    reviewed_by: 'relecteur-fictif',
    reviewed_at: '2026-10-28',
  };
}

/** A translation still to review (a draft): never served. */
export function toReview(text: string): StoredTranslation {
  return { status: 'a_relire', text, fr_hash: '0123456789abcdef' };
}

/** A French text, its translations still to translate unless given. */
export function localized(fr: string, translations: Partial<Omit<StoredText, 'fr'>> = {}): StoredText {
  return { fr, nl: TO_TRANSLATE, ar: TO_TRANSLATE, tr: TO_TRANSLATE, ...translations };
}

/** The date `days` ago in Brussels ("yyyy-mm-dd"). */
export function daysAgo(days: number): string {
  return addDays(todayInBrussels(), -days);
}

export interface OrganizationSeed {
  type?: OrganizationType;
  /** Appended to "E2E ". */
  label?: string;
  nameNl?: string | null;
  /** NIS code; the sandbox commune by default, null for none. */
  commune?: string | null;
  region?: Region;
  location?: GeoPoint;
  languages?: string[];
  phones?: StoredPhone[];
  email?: string | null;
  website?: string | null;
  onCall?: boolean;
  washingRoom?: boolean | null;
  services?: ('WASHING' | 'TRANSPORT' | 'REPATRIATION')[];
  repatriationCountries?: string[];
  serviceRegions?: Region[];
  /** Consulates only; MA by default for them. */
  country?: string;
  /** Content entries only: note, jurisdiction, documents, as in the YAML. */
  details?: Record<string, unknown> | null;
  verifiedAt?: string;
  withdrawn?: boolean;
}

export interface SeededOrganization {
  id: string;
  /** The content key, null for a mosque or a funeral home (back office). */
  key: string | null;
  name: string;
}

export type CemeteryStatus = 'EXISTING' | 'PLANNED';
export type PlotType = 'MUSLIM' | 'MULTIFAITH';
export type ResidentsRule = 'RESIDENTS_ONLY' | 'OPEN' | 'UNKNOWN';
export type Shroud = 'ALLOWED' | 'NOT_ALLOWED' | 'UNKNOWN';

export interface CemeterySeed {
  label?: string;
  nameNl?: string | null;
  /** NIS code; the sandbox commune by default. */
  commune?: string;
  /** The managing intercommunale; a new one of the sandbox by default. */
  manager?: SeededOrganization;
  status?: CemeteryStatus;
  plotType?: PlotType;
  address?: string | null;
  /** Null: a planned plot whose place is not published. The sandbox center by default. */
  location?: GeoPoint | null;
  residents?: ResidentsRule;
  residentCommunes?: string[];
  concession?: 'REQUIRED' | 'NOT_REQUIRED' | 'UNKNOWN';
  concessionBodies?: number | null;
  concessionYears?: number[];
  shroud?: Shroud;
  orientation?: 'QIBLA' | 'OTHER' | 'UNKNOWN';
  places?: { available: number; sources: StoredSource[]; verifiedAt: string } | null;
  phones?: StoredPhone[];
  note?: StoredText | null;
  verifiedAt?: string;
  withdrawn?: boolean;
}

export interface SeededCemetery {
  key: string;
  name: string;
  manager: SeededOrganization;
}

const CONTENT_TYPES: OrganizationType[] = ['COMMUNE', 'INTERCOMMUNALE', 'CONSULATE'];

/** Inserts the test's directory rows in the worker's sandbox, and deletes them after the test (support/fixtures.ts). */
export class Directory {
  private readonly organizationIds: string[] = [];
  private readonly cemeteryKeys: string[] = [];
  private readonly reportIds: string[] = [];

  constructor(
    private readonly db: Pool,
    readonly sandbox: Sandbox,
  ) {}

  async organization(seed: OrganizationSeed = {}): Promise<SeededOrganization> {
    const type = seed.type ?? 'MOSQUE';
    const content = CONTENT_TYPES.includes(type);
    const key = content ? e2eKey() : null;
    const name = `${E2E_PREFIX}${seed.label ?? `${type.toLowerCase()} fictive`}`;
    const location = seed.location ?? this.sandbox.center;
    const { rows } = await this.db.query<{ id: string }>(
      `insert into organization (type, managed_by, content_key, content_revision, name, name_nl, address, commune_nis,
         region, location, languages, phones, email, website, on_call, washing_room, services, repatriation_countries,
         service_regions, country, details, sources, verified_at, withdrawn_at)
       values ($1, $2, $3, $4, $5, $6, $7, $8, $9,
         ST_SetSRID(ST_MakePoint($10, $11), 4326)::geography, $12, $13::jsonb, $14, $15, $16, $17, $18, $19, $20, $21,
         $22::jsonb, $23::jsonb, $24, case when $25::boolean then now() end)
       returning id`,
      [
        type,
        content ? 'CONTENT' : 'BACKOFFICE',
        key,
        content ? 1 : null,
        name,
        seed.nameNl ?? null,
        'Rue Fictive 1, 6700 Arlon',
        seed.commune === undefined ? this.sandbox.communeNis : seed.commune,
        seed.region ?? 'WALLONIA',
        location.lon,
        location.lat,
        seed.languages ?? [],
        JSON.stringify(seed.phones ?? [{ number: '+3220000001', label: 'MAIN' }]),
        seed.email ?? null,
        seed.website ?? null,
        seed.onCall ?? false,
        seed.washingRoom ?? null,
        seed.services ?? [],
        seed.repatriationCountries ?? [],
        seed.serviceRegions ?? [],
        type === 'CONSULATE' ? (seed.country ?? 'MA') : null,
        seed.details === undefined || seed.details === null ? null : JSON.stringify(seed.details),
        content ? JSON.stringify([E2E_SOURCE]) : null,
        seed.verifiedAt ?? todayInBrussels(),
        seed.withdrawn ?? false,
      ],
    );
    const id = rows[0]?.id;
    if (id === undefined) throw new Error('insert into organization returned no id');
    this.organizationIds.push(id);
    return { id, key, name };
  }

  async cemetery(seed: CemeterySeed = {}): Promise<SeededCemetery> {
    const manager =
      seed.manager ?? (await this.organization({ type: 'INTERCOMMUNALE', label: 'Intercommunale fictive' }));
    if (manager.key === null) throw new Error('A cemetery manager is a content entry, with a key');
    const key = e2eKey();
    const name = `${E2E_PREFIX}${seed.label ?? 'Cimetière fictif'}`;
    const location = seed.location === undefined ? this.sandbox.center : seed.location;
    const places = seed.places ?? null;
    await this.db.query(
      `insert into cemetery (key, revision, name, name_nl, commune_nis, manager_key, status, plot_type, address, location,
         residents, resident_communes, concession, concession_bodies, concession_years, shroud, orientation,
         places_available, places_sources, places_verified_at, phones, email, website, note, sources, verified_at,
         imported_at, withdrawn_at)
       values ($1, 1, $2, $3, $4, $5, $6, $7, $8,
         case when $9::float8 is null then null else ST_SetSRID(ST_MakePoint($10, $9), 4326)::geography end,
         $11, $12, $13, $14, $15::smallint[], $16, $17, $18, $19::jsonb, $20, $21::jsonb, null, null, $22::jsonb,
         $23::jsonb, $24, now(), case when $25::boolean then now() end)`,
      [
        key,
        name,
        seed.nameNl ?? null,
        seed.commune ?? this.sandbox.communeNis,
        manager.key,
        seed.status ?? 'EXISTING',
        seed.plotType ?? 'MULTIFAITH',
        seed.address === undefined ? 'Chemin Fictif 3, 6700 Arlon' : seed.address,
        location?.lat ?? null,
        location?.lon ?? null,
        seed.residents ?? 'UNKNOWN',
        seed.residentCommunes ?? [],
        seed.concession ?? 'UNKNOWN',
        seed.concessionBodies ?? null,
        seed.concessionYears ?? [],
        seed.shroud ?? 'UNKNOWN',
        seed.orientation ?? 'UNKNOWN',
        places?.available ?? null,
        places === null ? null : JSON.stringify(places.sources),
        places?.verifiedAt ?? null,
        JSON.stringify(seed.phones ?? []),
        seed.note === undefined || seed.note === null ? null : JSON.stringify(seed.note),
        JSON.stringify([E2E_SOURCE]),
        seed.verifiedAt ?? todayInBrussels(),
        seed.withdrawn ?? false,
      ],
    );
    this.cemeteryKeys.push(key);
    return { key, name, manager };
  }

  /** Deletes this report after the test: a report on a real entry of the directory, which no cleanup reaches. */
  forgetReport(id: string): void {
    this.reportIds.push(id);
  }

  /**
   * Deletes what the test inserted: the announcements of its organizations and cemeteries (M2-16), reports (they also go
   * with their entry), the publishers of its organizations (M2-15), cemeteries, then organizations.
   */
  async clean(): Promise<void> {
    await inTransaction(this.db, async (client) => {
      await client.query(
        `delete from announcement where organization_id = any($1::uuid[]) or mosque_id = any($1::uuid[])
           or burial_cemetery_key = any($2::text[])`,
        [this.organizationIds, this.cemeteryKeys],
      );
      await client.query(
        'delete from report where id = any($1::uuid[]) or cemetery_key = any($2::text[]) or organization_id = any($3::uuid[])',
        [this.reportIds, this.cemeteryKeys, this.organizationIds],
      );
      await client.query('delete from publisher where organization_id = any($1::uuid[])', [this.organizationIds]);
      await client.query('delete from cemetery where key = any($1::text[])', [this.cemeteryKeys]);
      await client.query('delete from organization where id = any($1::uuid[])', [this.organizationIds]);
    });
  }
}

/** Creates the sandbox commune of a worker, and removes what a crashed worker with the same index left in it. */
export async function createSandbox(db: Pool, sandbox: Sandbox): Promise<void> {
  await inTransaction(db, async (client) => {
    await client.query(
      `insert into commune (nis_code, name_fr, region) values ($1, $2, 'WALLONIA')
       on conflict (nis_code) do update set name_fr = excluded.name_fr`,
      [sandbox.communeNis, sandbox.communeName],
    );
    await deleteSandboxRows(client, sandbox);
  }).catch((error: unknown) => {
    throw new Error('Cannot write test data to the database: is the stack up, and is infra/.env the current one?', {
      cause: error,
    });
  });
}

export async function dropSandbox(db: Pool, sandbox: Sandbox): Promise<void> {
  await inTransaction(db, async (client) => {
    await deleteSandboxRows(client, sandbox);
    await client.query('delete from commune where nis_code = $1', [sandbox.communeNis]);
  });
}

async function deleteSandboxRows(
  client: { query: (sql: string, params: unknown[]) => Promise<unknown> },
  sandbox: Sandbox,
): Promise<void> {
  const organizations = 'select id from organization where commune_nis = $1';
  await client.query(
    `delete from announcement where organization_id in (${organizations}) or mosque_id in (${organizations})
       or burial_cemetery_key in (select key from cemetery where commune_nis = $1)`,
    [sandbox.communeNis],
  );
  await client.query(
    `delete from report where cemetery_key in (select key from cemetery where commune_nis = $1)
       or organization_id in (${organizations})`,
    [sandbox.communeNis],
  );
  await client.query(`delete from publisher where organization_id in (${organizations})`, [sandbox.communeNis]);
  await client.query(
    `delete from cemetery where commune_nis = $1
       or manager_key in (select content_key from organization where commune_nis = $1)`,
    [sandbox.communeNis],
  );
  await client.query(`delete from organization where commune_nis = $1`, [sandbox.communeNis]);
}

/** The active organization of the real content with this key (content/directory/), as the import stored it. */
export async function contentOrganization(
  db: Pool,
  where: { type: OrganizationType },
): Promise<{ id: string; key: string; name: string }> {
  const { rows } = await db.query<{ id: string; key: string; name: string }>(
    `select id, content_key as key, name from organization
     where managed_by = 'CONTENT' and type = $1 and withdrawn_at is null and name not like $2
     order by content_key limit 1`,
    [where.type, `${E2E_PREFIX}%`],
  );
  const [row] = rows;
  if (!row) throw new Error(`No active ${where.type} imported from content/: is the content import of the stack done?`);
  return row;
}

/** A rule verified more than this many days ago is shown with a warning (N10, rule S5 of M2-12). */
export const STALE_AFTER_DAYS = 180;

/** An active cemetery of the real content (content/directory/cemeteries/), as the import stored it. */
export async function contentCemetery(
  db: Pool,
  { pick = 'first' }: { pick?: 'first' | 'any' } = {},
): Promise<{ key: string; name: string }> {
  const { rows } = await db.query<{ key: string; name: string }>(
    `select key, name from cemetery where withdrawn_at is null and key not like $1 and status = 'EXISTING'
     order by ${pick === 'any' ? 'random()' : 'key'} limit 1`,
    [`${E2E_KEY_PREFIX}%`],
  );
  const [row] = rows;
  if (!row) throw new Error('No active cemetery imported from content/: is the content import of the stack done?');
  return row;
}

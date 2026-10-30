import { randomBytes } from 'node:crypto';

import type { Pool, PoolClient } from 'pg';

import { E2E_CHECKLIST_SHA_PREFIX } from './db';
import { E2E_SOURCE, localized, type StoredSource, type StoredText } from './directory';
import { todayInBrussels } from './time';

// Checklists of the 72 hours (M2-12) inserted in SQL, as the content import stores them: `content` holds the validated
// YAML tree in snake_case, which the API reads back through its model (backend ChecklistRepository). Test rows are in
// Wallonia, where the repository has no checklist (M2-12 spec, section 7), and their SHA-256 starts with "e2e0".
// A region has one checklist per destination (primary key): the tests that insert some take a lock, so that they run
// one at a time whatever the number of workers (Checklists below).

export const CHECKLISTS = '/api/v1/checklists';

/** The region of the tests' checklists: no content file of the repository is about it. */
export const TEST_REGION = 'WALLONIA';

export type Destination = 'BURIAL_BE' | 'REPATRIATION_MA' | 'REPATRIATION_TR' | 'REPATRIATION_OTHER' | 'UNDECIDED';
export type ChecklistStatus = 'DRAFT' | 'IN_REVIEW' | 'PUBLISHED';
export type CallKind = 'FUNERAL_HOME' | 'MOSQUE' | 'CONSULATE' | 'COMMUNE' | 'INTERCOMMUNALE' | 'CEMETERY';

export interface StoredReviewer {
  id: string;
  type: 'FUNERAL_HOME' | 'MOSQUE' | 'OTHER';
  name: string;
  /** The partner's written consent to be named (ADR 0006, amendment of 2026-10-29); false when absent. */
  name_public?: boolean;
  reviewed_at: string;
}

export interface StoredCall {
  kind: CallKind;
  key?: string;
}

export interface StoredStep {
  id: string;
  moment: 'NOW' | 'WITHIN_24H' | 'WITHIN_72H' | 'AFTER';
  death_places?: ('HOSPITAL' | 'HOME' | 'OTHER')[];
  title: StoredText;
  details?: StoredText;
  who: StoredText;
  where?: StoredText;
  documents: { role: 'BRING' | 'RECEIVE'; text: StoredText }[];
  cost: { kind: 'FREE' | 'RANGE' | 'UNKNOWN'; min_eur?: number; max_eur?: number; note?: StoredText };
  duration?: StoredText;
  calls?: StoredCall[];
  sources: StoredSource[];
  verified_at: string;
  to_verify?: { ask: StoredCall };
  reviewed_by: string[];
}

interface Sourced {
  sources: StoredSource[];
  verified_at: string;
  to_verify?: { ask: StoredCall };
}

export interface StoredSummary {
  delay: Sourced & { text: StoredText };
  cost: Sourced & { cost: StoredStep['cost'] };
  documents: Sourced & { items: StoredStep['documents'] };
  attendance: Sourced & { text: StoredText };
  reviewed_by: string[];
}

/** A checklist file (content/schema/checklist.schema.json), as the import stores it in `checklist.content`. */
export interface StoredChecklist {
  region: string;
  destination: Destination;
  status: ChecklistStatus;
  reviewers: StoredReviewer[];
  retired_step_ids?: string[];
  summary?: StoredSummary;
  steps: StoredStep[];
}

export const FUNERAL_HOME_REVIEWER: StoredReviewer = {
  id: 'pf-fictif-2026-10',
  type: 'FUNERAL_HOME',
  name: 'Pompes funèbres Fictif',
  reviewed_at: '2026-10-20',
};

export const MOSQUE_REVIEWER: StoredReviewer = {
  id: 'mosquee-fictif-2026-10',
  type: 'MOSQUE',
  name: 'Mosquée Fictif',
  reviewed_at: '2026-10-22',
};

const REVIEWED_BY = [FUNERAL_HOME_REVIEWER.id, MOSQUE_REVIEWER.id];

/** A step with one text of each kind, verified today; `overrides` replace its fields. */
export function step(id: string, overrides: Partial<StoredStep> = {}): StoredStep {
  return {
    id,
    moment: 'NOW',
    title: localized(`Étape fictive ${id}`),
    who: localized('Un acteur fictif fait la démarche.'),
    documents: [{ role: 'BRING', text: localized('Un document fictif') }],
    cost: { kind: 'FREE' },
    sources: [E2E_SOURCE],
    verified_at: todayInBrussels(),
    reviewed_by: REVIEWED_BY,
    ...overrides,
  };
}

/** The four criteria of a destination's summary (A6), verified on `verifiedAt` (today by default). */
export function summary(label: string, verifiedAt = todayInBrussels()): StoredSummary {
  const sourced = { sources: [E2E_SOURCE], verified_at: verifiedAt };
  return {
    delay: { ...sourced, text: localized(`Délai fictif ${label}`) },
    cost: { ...sourced, cost: { kind: 'RANGE', min_eur: 100, max_eur: 900, note: localized(`Coût fictif ${label}`) } },
    documents: { ...sourced, items: [{ role: 'RECEIVE', text: localized(`Document fictif ${label}`) }] },
    attendance: { ...sourced, text: localized(`Présence fictive ${label}`), to_verify: { ask: { kind: 'MOSQUE' } } },
    reviewed_by: REVIEWED_BY,
  };
}

/** A checklist of the test region: one step, a summary unless UNDECIDED, reviewed by two partners (N11). */
export function checklist(destination: Destination, overrides: Partial<StoredChecklist> = {}): StoredChecklist {
  return {
    region: TEST_REGION,
    destination,
    status: 'PUBLISHED',
    reviewers: [FUNERAL_HOME_REVIEWER, MOSQUE_REVIEWER],
    ...(destination === 'UNDECIDED' ? {} : { summary: summary(destination) }),
    steps: [step('etape-fictive-unique')],
    ...overrides,
  };
}

/** A SHA-256 of the tests: "e2e0" and 60 random hexadecimal digits. */
function e2eSha256(): string {
  return `${E2E_CHECKLIST_SHA_PREFIX}${randomBytes(30).toString('hex')}`;
}

/** Advisory lock key (two int4) of the tests' checklists: "JNZ" and "C4EC" (checklist) in hex. */
const LOCK = [0x4a4e5a, 0xc4ec] as const;

/**
 * The checklists of one test. The test holds the lock of the test region from its first insert to its end, on a
 * connection of its own: tests of other workers that insert checklists wait (the run lock already keeps other runs out).
 */
export class Checklists {
  private client: PoolClient | undefined;

  constructor(private readonly db: Pool) {}

  private async locked(): Promise<PoolClient> {
    if (this.client === undefined) {
      const client = await this.db.connect();
      try {
        await client.query('select pg_advisory_lock($1, $2)', [...LOCK]);
        // What an earlier test of this run left if its cleanup failed.
        await client.query('delete from checklist where sha256 like $1', [`${E2E_CHECKLIST_SHA_PREFIX}%`]);
      } catch (error) {
        client.release(error as Error);
        throw error;
      }
      this.client = client;
    }
    return this.client;
  }

  /** Inserts `file` as the import would (status, revision), withdrawn when asked. */
  async insert(file: StoredChecklist, { revision = 1, withdrawn = false } = {}): Promise<void> {
    const client = await this.locked();
    await client.query(
      `insert into checklist (region, destination, status, revision, content, sha256, imported_at, withdrawn_at)
       values ($1, $2, $3, $4, $5::jsonb, $6, now(), case when $7::boolean then now() end)`,
      [file.region, file.destination, file.status, revision, JSON.stringify(file), e2eSha256(), withdrawn],
    );
  }

  /** Takes the lock without inserting anything: for a test that needs the test region empty. */
  async empty(): Promise<void> {
    await this.locked();
  }

  /** Deletes the tests' checklists and releases the lock. */
  async clean(): Promise<void> {
    const client = this.client;
    if (client === undefined) return;
    this.client = undefined;
    try {
      await client.query('delete from checklist where sha256 like $1', [`${E2E_CHECKLIST_SHA_PREFIX}%`]);
      await client.query('select pg_advisory_unlock($1, $2)', [...LOCK]);
      client.release();
    } catch (error) {
      // A connection whose state is unknown is closed, which also releases the lock.
      client.release(error as Error);
      throw error;
    }
  }
}

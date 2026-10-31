import { type APIRequestContext, type APIResponse, expect } from '@playwright/test';

import { getAllPages, getJson, type Page, type QueryParams } from './api';

// The public content routes (M2-12, M2-13): checklists, organizations, cemeteries and communes. Read only, without
// authentication, with an ETag to revalidate a kept copy (ADR 0006, amendment of 2026-10-29).

export const ORGANIZATIONS = '/api/v1/organizations';
export const CEMETERIES = '/api/v1/cemeteries';
export const COMMUNES = '/api/v1/communes';

export type Language = 'FR' | 'NL' | 'AR' | 'TR';

/** A text of the content in the language actually served (S3). */
export interface Text {
  text: string;
  lang: Language;
}

export interface Source {
  label: string;
  url: string | null;
}

export interface CallView {
  kind: string;
  organizationId: string | null;
  cemeteryKey: string | null;
}

export interface ToVerifyView {
  ask: CallView;
}

export interface DocumentView {
  role: 'BRING' | 'RECEIVE';
  text: Text;
}

export interface CostView {
  kind: 'FREE' | 'RANGE' | 'UNKNOWN';
  minEur: number | null;
  maxEur: number | null;
  note: Text | null;
}

interface SourcedView {
  sources: Source[];
  verifiedAt: string;
  stale: boolean;
  toVerify: ToVerifyView | null;
}

export type SourcedTextView = SourcedView & { text: Text };
export type SourcedDocumentsView = SourcedView & { items: DocumentView[] };

export interface SummaryView {
  delay: SourcedTextView;
  cost: SourcedView & { cost: CostView };
  documents: SourcedDocumentsView;
  attendance: SourcedTextView;
  reviewedBy: string[];
}

export interface StepView {
  id: string;
  moment: string;
  deathPlaces: string[];
  title: Text;
  details: Text | null;
  who: Text;
  where: Text | null;
  documents: DocumentView[];
  cost: CostView;
  duration: Text | null;
  calls: CallView[];
  sources: Source[];
  verifiedAt: string;
  stale: boolean;
  toVerify: ToVerifyView | null;
  reviewedBy: string[];
}

export interface Reviewer {
  id: string;
  type: string;
  /** The partner's name only with its written consent (name_public), null otherwise (M2-12 amendment, point 1). */
  name: string | null;
  reviewedAt: string;
}

export interface ComparisonView {
  destination: string;
  revision: number;
  status: string;
  reviewers: Reviewer[];
  summary: SummaryView;
}

export interface ChecklistView {
  region: string;
  destination: string;
  revision: number;
  status: string;
  lang: Language;
  fallback: boolean;
  reviewers: Reviewer[];
  oldestVerifiedAt: string;
  stale: boolean;
  steps: StepView[];
  summary: SummaryView | null;
  comparison: ComparisonView[] | null;
}

export interface CommuneRef {
  nisCode: string;
  nameFr: string;
  nameNl: string | null;
}

export interface PhoneView {
  number: string;
  label: string;
  alwaysOpen: boolean;
  hours: { days: string[]; opens: string; closes: string }[] | null;
  timeZone: string;
}

export interface OrganizationView {
  id: string;
  key: string | null;
  type: string;
  name: string;
  nameNl: string | null;
  address: string;
  commune: CommuneRef | null;
  region: string;
  location: { lat: number; lon: number };
  distanceM: number | null;
  languages: string[];
  phones: PhoneView[];
  email: string | null;
  website: string | null;
  onCall: boolean;
  washingRoom: boolean | null;
  services: string[];
  repatriationCountries: string[];
  serviceRegions: string[];
  country: string | null;
  jurisdiction: SourcedTextView | null;
  documents: SourcedDocumentsView | null;
  note: Text | null;
  sources: Source[];
  verifiedAt: string;
  stale: boolean;
}

export interface CemeteryView {
  key: string;
  name: string;
  nameNl: string | null;
  status: 'EXISTING' | 'PLANNED';
  plotType: 'MUSLIM' | 'MULTIFAITH';
  commune: CommuneRef;
  region: string;
  manager: {
    id: string;
    key: string;
    type: string;
    name: string;
    nameNl: string | null;
    commune: CommuneRef | null;
    region: string;
  };
  address: string | null;
  location: { lat: number; lon: number } | null;
  distanceM: number | null;
  conditions: {
    residents: { rule: string; communes: CommuneRef[] };
    concession: { rule: string; bodies: number | null; durationsYears: number[] };
    shroud: string;
    orientation: string;
  };
  places: { available: number; sources: Source[]; verifiedAt: string; stale: boolean } | null;
  phones: PhoneView[];
  email: string | null;
  website: string | null;
  note: Text | null;
  sources: Source[];
  verifiedAt: string;
  stale: boolean;
}

export interface Commune extends CommuneRef {
  region: string;
}

/** Every element of every page of a directory search, in order. */
export async function searchAll<T>(request: APIRequestContext, path: string, params: QueryParams): Promise<T[]> {
  const pages = await getAllPages<T>(request, path, params, { maxPages: 50 });
  return pages.flatMap((page: Page<T>) => page.data);
}

export function searchOrganizations(request: APIRequestContext, params: QueryParams): Promise<OrganizationView[]> {
  return searchAll<OrganizationView>(request, ORGANIZATIONS, params);
}

export function searchCemeteries(request: APIRequestContext, params: QueryParams): Promise<CemeteryView[]> {
  return searchAll<CemeteryView>(request, CEMETERIES, params);
}

export function getOrganization(request: APIRequestContext, id: string, lang: Language): Promise<OrganizationView> {
  return getJson<OrganizationView>(request, `${ORGANIZATIONS}/${id}`, { lang });
}

export function getCemetery(request: APIRequestContext, key: string, lang: Language): Promise<CemeteryView> {
  return getJson<CemeteryView>(request, `${CEMETERIES}/${key}`, { lang });
}

/** The query string with a repeated parameter (`status=EXISTING&status=PLANNED`). */
export function repeated(params: Record<string, string | number | (string | number)[]>): URLSearchParams {
  const search = new URLSearchParams();
  for (const [name, value] of Object.entries(params)) {
    for (const item of Array.isArray(value) ? value : [value]) search.append(name, String(item));
  }
  return search;
}

/** What a 200 of a content route carries to be revalidated: a strong ETag and Cache-Control: no-cache. */
export function expectRevalidatable(response: APIResponse): string {
  const headers = response.headers();
  expect(headers.etag, 'strong ETag of a 200').toMatch(/^"[^"]+"$/);
  expect(headers['cache-control']).toBe('no-cache');
  return headers.etag ?? '';
}

/**
 * A problem never carries an ETag nor Cache-Control (M2-12 spec, section 4, and amendment of 2026-10-29, point 4). The
 * request fixture checks it on every problem of every test too (support/contract.ts).
 */
export function expectNotCached(response: APIResponse): void {
  const headers = response.headers();
  expect(headers.etag, `no ETag on a ${response.status()}`).toBeUndefined();
  expect(headers['cache-control'], `no Cache-Control on a ${response.status()}`).toBeUndefined();
}

/**
 * GET `path`, then the same request with its ETag in If-None-Match: 304 without a body, with the same ETag. Returns the
 * ETag.
 */
export async function expectRevalidation(
  request: APIRequestContext,
  path: string,
  params?: QueryParams,
): Promise<string> {
  const first = await request.get(path, { params });
  expect(first.status(), await first.text()).toBe(200);
  const etag = expectRevalidatable(first);

  const again = await request.get(path, { params, headers: { 'if-none-match': etag } });
  expect(again.status(), await again.text()).toBe(304);
  expect(await again.text()).toBe('');
  expect(again.headers().etag).toBe(etag);
  return etag;
}

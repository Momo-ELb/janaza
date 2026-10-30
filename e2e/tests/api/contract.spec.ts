import { randomUUID } from 'node:crypto';

import type { APIRequestContext, APIResponse } from '@playwright/test';

import { checklist, CHECKLISTS, type Checklists, TEST_REGION } from '../../support/checklists';
import { CEMETERIES, COMMUNES, ORGANIZATIONS } from '../../support/content-api';
import { E2E_COMMENT_MARKER } from '../../support/db';
import {
  daysAgo,
  type Directory,
  E2E_SOURCE,
  localized,
  reviewed,
  type SeededCemetery,
  type SeededOrganization,
} from '../../support/directory';
import { expect, test } from '../../support/fixtures';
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
}

/** For each documented status of an operation, a request that gets it. */
type Recipe = Record<string, (context: Context) => Promise<APIResponse>>;

/** The request again, with the ETag of its first answer in If-None-Match. */
async function notModified(request: APIRequestContext, path: string, params: Record<string, string>) {
  const etag = (await request.get(path, { params })).headers().etag ?? '';
  return request.get(path, { params, headers: { 'if-none-match': etag } });
}

const UNDECIDED = `${CHECKLISTS}/${TEST_REGION}/UNDECIDED`;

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
};

/** Documented responses deliberately not triggered here, with the test that covers them instead. */
const coveredElsewhere: Record<string, Record<string, string>> = {
  // The global limit (60 requests a minute) is shared by the whole run: it is spent once every other test is done.
  'POST /api/v1/reports': { 429: 'tests/last/report-limit.spec.ts, 429 once the global limit is spent' },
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

  test('documents no security requirement on the public operations', async ({ request }) => {
    const document = await fetchOpenApi(request);

    const publicOperations = operationsOf(document).filter(
      ({ path }) => path !== '/api/v1/me' && !path.startsWith('/api/v1/me/'),
    );

    for (const { key, operation: documented } of publicOperations) {
      expect(documented.security ?? document.security ?? [], key).toEqual([]);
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
    test(`${key} answers each documented response as documented`, async ({ request, directory, checklists }) => {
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
      await directory.organization({ type: 'MOSQUE', label: 'Mosquée Fictive', washingRoom: null });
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
      const context: Context = { request, directory, organization, cemetery };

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

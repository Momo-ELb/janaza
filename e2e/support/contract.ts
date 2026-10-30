import { type APIRequestContext, type APIResponse, expect } from '@playwright/test';

import { PROBLEM_JSON } from './api';
import { NO_STORE } from './auth';
import { baseURL } from './env';
import { API_DOCS, type OpenApiDocument, operationsOf, schemaValidator } from './openapi';

// Contract check of every response (CLAUDE.md: OpenAPI 3 generated from the code). The `request` fixture of the tests
// is wrapped (support/fixtures.ts): each answer of an operation documented on /v3/api-docs is checked against the
// document before the test sees it, whatever the test then asserts. A request whose method and path match no documented
// operation (an unknown route, a 405) is not checked here: its test asserts the problem itself.
//
// For a documented operation:
// - the status is documented, or is a problem any route may answer (406 for an Accept without JSON, 415 for a body that
//   is not JSON: M2-13 spec, section 8), then as an RFC 9457 problem of the document's Problem schema;
// - the Content-Type is one the response documents, and the body matches its schema; a response documented without
//   content (a 304) has neither;
// - each header the response documents (ETag, Cache-Control, Retry-After) is present.
// HEAD is checked against the GET operation of the same path, without a body.
//
// And for every problem of the backend, documented operation or not (an unknown route, a 405, a refused URL): no ETag,
// and no Cache-Control, so that no cache keeps an error (M2-12 amendment of 2026-10-29, point 4). The account routes are
// the one exception: Spring Security makes every answer there, problems included, no-store (support/auth.ts).

/** Statuses any operation may answer without documenting them, with the problem type they carry. */
const CROSS_CUTTING_PROBLEMS: Record<string, string> = {
  406: '/problems/not-acceptable',
  415: '/problems/unsupported-media-type',
};

const PROBLEM_SCHEMA = { $ref: '#/components/schemas/Problem' };

/** The account routes (backend SecurityConfiguration.ACCOUNT_PATHS), a path parameter after "me" included. */
const ACCOUNT_PATH = /^\/api\/v1\/me(?:[/;]|$)/;

/** A problem is never kept by a cache: no ETag, and no Cache-Control but the no-store of the account routes. */
function expectProblemNotCached(method: string, pathname: string, response: APIResponse): void {
  const headers = response.headers();
  if (headers['content-type'] !== PROBLEM_JSON) return;
  const where = `${method} ${pathname}: the ${response.status()} problem`;
  const account = ACCOUNT_PATH.test(pathname);
  expect(headers.etag, `${where} carries no ETag`).toBeUndefined();
  expect(
    headers['cache-control'],
    account ? `${where} is no-store, as every answer of an account route` : `${where} carries no Cache-Control`,
  ).toBe(account ? NO_STORE['cache-control'] : undefined);
}

/** The documented operation of a method and a path ("/api/v1/cemeteries/e2e-1a2b"), if any. */
interface Matched {
  key: string;
  responses: OpenApiDocument['paths'][string][string]['responses'];
  hasRequestBody: boolean;
}

function templateRegex(template: string): RegExp {
  const pattern = template
    .split(/(\{[^}]+\})/)
    .map((part) => (part.startsWith('{') ? '[^/]+' : part.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')))
    .join('');
  return new RegExp(`^${pattern}$`);
}

class Contract {
  private readonly validate: (schema: unknown, body: unknown) => string[];
  private readonly operations: { method: string; regex: RegExp; matched: Matched }[];

  constructor(document: OpenApiDocument) {
    this.validate = schemaValidator(document);
    this.operations = operationsOf(document).map(({ key, method, path, operation }) => ({
      method: method.toUpperCase(),
      regex: templateRegex(path),
      matched: { key, responses: operation.responses, hasRequestBody: operation.requestBody !== undefined },
    }));
  }

  private find(method: string, pathname: string): Matched | undefined {
    const documentedMethod = method === 'HEAD' ? 'GET' : method;
    return this.operations.find((operation) => operation.method === documentedMethod && operation.regex.test(pathname))
      ?.matched;
  }

  async check(method: string, response: APIResponse): Promise<void> {
    const pathname = new URL(response.url()).pathname;
    expectProblemNotCached(method, pathname, response);
    const operation = this.find(method, pathname);
    if (operation === undefined) return;
    const where = `contract of ${operation.key} (${method} ${pathname})`;
    const status = String(response.status());
    const headers = response.headers();
    const contentType = headers['content-type'];
    const body = await response.body();
    const documented = operation.responses[status] ?? operation.responses.default;

    if (documented === undefined) {
      const problemType = CROSS_CUTTING_PROBLEMS[status];
      const allowed = problemType !== undefined && (status !== '415' || operation.hasRequestBody);
      expect(allowed, `${where}: status ${status} is not documented`).toBe(true);
      expect(contentType, `${where}: ${status} is a problem`).toBe(PROBLEM_JSON);
      if (method !== 'HEAD') {
        const problem = JSON.parse(body.toString('utf8')) as { type?: unknown };
        expect(this.validate(PROBLEM_SCHEMA, problem), `${where}: ${status} matches Problem`).toEqual([]);
        expect(problem.type, `${where}: type of the ${status} problem`).toBe(problemType);
      }
      return;
    }

    const content = documented.content ?? {};
    const mediaTypes = Object.keys(content);
    if (mediaTypes.length === 0) {
      expect(contentType, `${where}: ${status} is documented without content`).toBeUndefined();
      expect(body.length, `${where}: ${status} is documented without a body`).toBe(0);
    } else {
      expect(mediaTypes, `${where}: Content-Type of ${status}`).toContain(contentType);
      if (method !== 'HEAD' && contentType !== undefined) {
        const schema = content[contentType]?.schema;
        const errors = this.validate(schema, JSON.parse(body.toString('utf8')));
        expect(errors, `${where}: ${status} body matches the documented schema`).toEqual([]);
      }
    }
    const documentedHeaders = (documented as { headers?: Record<string, unknown> }).headers ?? {};
    for (const name of Object.keys(documentedHeaders)) {
      expect(headers[name.toLowerCase()], `${where}: documented header ${name} of ${status}`).toBeDefined();
    }
  }
}

/** The backend under test: answers from elsewhere (the fake FCM) are not checked. */
const BACKEND_ORIGIN = new URL(baseURL).origin;

/** One document per worker: it does not change during a run. */
let contract: Promise<Contract> | undefined;

function contractOf(request: APIRequestContext): Promise<Contract> {
  if (contract === undefined) {
    const loading = (async () => {
      const response = await request.get(`${BACKEND_ORIGIN}${API_DOCS}`);
      await expect(response, `OpenAPI document on ${API_DOCS}`).toBeOK();
      return new Contract((await response.json()) as OpenApiDocument);
    })();
    // A failed load (backend down) is retried by the next request rather than failing every later test.
    loading.catch(() => {
      if (contract === loading) contract = undefined;
    });
    contract = loading;
  }
  return contract;
}

type Method = 'get' | 'head' | 'post' | 'put' | 'patch' | 'delete' | 'fetch';
const METHODS = new Set<string>(['get', 'head', 'post', 'put', 'patch', 'delete', 'fetch']);

/** The HTTP method a call sends: the method's name, or the `method` option of `fetch` (GET by default). */
function httpMethod(name: Method, args: unknown[]): string {
  if (name !== 'fetch') return name.toUpperCase();
  const options = args[1] as { method?: string } | undefined;
  const request = args[0] as { method?: () => string } | string;
  return (options?.method ?? (typeof request === 'string' ? undefined : request.method?.()) ?? 'GET').toUpperCase();
}

/**
 * `request` whose answers are checked against the OpenAPI document of the backend before they are returned. The other
 * members of the context (storageState, dispose...) are the original ones.
 */
export function contractChecked(request: APIRequestContext): APIRequestContext {
  return new Proxy(request, {
    get(target, property, receiver) {
      const member: unknown = Reflect.get(target, property, receiver);
      if (typeof property !== 'string' || !METHODS.has(property) || typeof member !== 'function') {
        return typeof member === 'function' ? (member as (...args: unknown[]) => unknown).bind(target) : member;
      }
      const call = member as (...args: unknown[]) => Promise<APIResponse>;
      return async (...args: unknown[]): Promise<APIResponse> => {
        const response = await call.apply(target, args);
        if (new URL(response.url()).origin === BACKEND_ORIGIN) {
          await (await contractOf(target)).check(httpMethod(property as Method, args), response);
        }
        return response;
      };
    },
  });
}

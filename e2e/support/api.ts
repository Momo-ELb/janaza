import { type APIRequestContext, type APIResponse, expect } from '@playwright/test';

// What every /api/v1 endpoint shares: JSON responses, cursor pagination, RFC 9457 problem details (CLAUDE.md).

/** Query parameters; a URLSearchParams repeats a parameter (e.g. commune=…&commune=…). */
export type QueryParams = Record<string, string | number> | URLSearchParams;

/** Identifiers of the rows the backend creates (CLAUDE.md: UUID v7). */
export const UUID_V7 = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

export const PROBLEM_JSON = 'application/problem+json';

export interface Pagination {
  nextCursor: string | null;
  hasMore: boolean;
}

export interface Page<T> {
  data: T[];
  pagination: Pagination;
}

export interface Problem {
  type: string;
  title: string;
  status: number;
  detail: string | null;
  instance: string | null;
  errors?: { parameter: string; message: string }[];
}

/** GET a JSON resource and expect 200. */
export async function getJson<T>(
  request: APIRequestContext,
  path: string,
  params?: QueryParams,
  headers?: Record<string, string>,
): Promise<T> {
  const response = await request.get(path, { params, headers });
  await expect(response).toBeOK();
  expect(response.status()).toBe(200);
  expect(response.headers()['content-type']).toBe('application/json');
  return (await response.json()) as T;
}

function withCursor(params: QueryParams, cursor: string): QueryParams {
  if (params instanceof URLSearchParams) {
    const next = new URLSearchParams(params);
    next.set('cursor', cursor);
    return next;
  }
  return { ...params, cursor };
}

/** Follows `nextCursor` from the first page to the last one. */
export async function getAllPages<T>(
  request: APIRequestContext,
  path: string,
  params: QueryParams,
  { maxPages = 10, headers }: { maxPages?: number; headers?: Record<string, string> } = {},
): Promise<Page<T>[]> {
  const pages: Page<T>[] = [];
  let cursor: string | null = null;
  do {
    const page: Page<T> = await getJson<Page<T>>(
      request,
      path,
      cursor === null ? params : withCursor(params, cursor),
      headers,
    );
    expect(page.pagination.nextCursor !== null, 'a next cursor is given exactly when there are more results').toBe(
      page.pagination.hasMore,
    );
    pages.push(page);
    cursor = page.pagination.nextCursor;
  } while (cursor !== null && pages.length < maxPages);
  expect(cursor, `more than ${maxPages} pages`).toBeNull();
  return pages;
}

/** RFC 9457 problem details with the given status and type. */
export async function expectProblem(
  response: APIResponse,
  expected: { status: number; type: string; title: string },
): Promise<Problem> {
  expect(response.status(), await response.text()).toBe(expected.status);
  expect(response.headers()['content-type']).toBe(PROBLEM_JSON);
  const problem = (await response.json()) as Problem;
  expect(problem).toMatchObject({ ...expected, detail: expect.any(String) });
  return problem;
}

/** 400 /problems/invalid-parameter listing exactly these parameters, in this order. */
export async function expectInvalidParameters(response: APIResponse, parameters: string[]): Promise<Problem> {
  const problem = await expectProblem(response, {
    status: 400,
    type: '/problems/invalid-parameter',
    title: 'Invalid parameter',
  });
  expect(problem.errors).toEqual(parameters.map((parameter) => ({ parameter, message: expect.any(String) })));
  return problem;
}

/** 400 /problems/invalid-parameter on one parameter, with its message when given. */
export async function expectInvalidParameter(
  response: APIResponse,
  parameter: string,
  message?: string,
): Promise<void> {
  const problem = await expectInvalidParameters(response, [parameter]);
  if (message !== undefined) expect(problem.errors?.[0]?.message).toBe(message);
}

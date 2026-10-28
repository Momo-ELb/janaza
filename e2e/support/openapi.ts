import { type APIRequestContext, type APIResponse, expect } from '@playwright/test';
import Ajv2020 from 'ajv/dist/2020';
import addFormats from 'ajv-formats';

// The OpenAPI 3.1 document published by the backend (/v3/api-docs), and validation of responses against its schemas.

export const API_DOCS = '/v3/api-docs';

export interface MediaType {
  schema?: unknown;
}

/** Security requirements: each one names schemes with their scopes. */
export type Security = Record<string, string[]>[];

export interface Operation {
  summary?: string;
  security?: Security;
  requestBody?: { content?: Record<string, MediaType> };
  responses: Record<string, { description?: string; content?: Record<string, MediaType> }>;
}

export interface OpenApiDocument {
  openapi: string;
  info: { title: string; version: string; description?: string };
  security?: Security;
  paths: Record<string, Record<string, Operation>>;
  components: { schemas?: Record<string, unknown>; securitySchemes?: Record<string, Record<string, unknown>> };
}

export interface DocumentedOperation {
  /** "GET /api/v1/announcements/{id}" */
  key: string;
  method: string;
  path: string;
  operation: Operation;
}

const METHODS = new Set(['get', 'put', 'post', 'delete', 'patch', 'head', 'options']);

export async function fetchOpenApi(request: APIRequestContext): Promise<OpenApiDocument> {
  const response = await request.get(API_DOCS);
  await expect(response, `OpenAPI document on ${API_DOCS}`).toBeOK();
  return (await response.json()) as OpenApiDocument;
}

export function operationsOf(document: OpenApiDocument): DocumentedOperation[] {
  return Object.entries(document.paths).flatMap(([path, item]) =>
    Object.entries(item)
      .filter(([method]) => METHODS.has(method))
      .map(([method, operation]) => ({ key: `${method.toUpperCase()} ${path}`, method, path, operation })),
  );
}

/** Validates bodies against the schemas of the document; returns the errors, empty when the body conforms. */
export function schemaValidator(document: OpenApiDocument): (schema: unknown, body: unknown) => string[] {
  const base = 'https://janaza.invalid/openapi.json';
  const ajv = new Ajv2020({ strict: false, allErrors: true });
  addFormats(ajv);
  ajv.addSchema({ $id: base, components: document.components });
  return (schema, body) => {
    // References are relative to the document: point them at the copy of its components.
    const absolute = JSON.parse(JSON.stringify(schema).replaceAll('"#/components/', `"${base}#/components/`)) as object;
    const validate = ajv.compile(absolute);
    return validate(body)
      ? []
      : (validate.errors ?? []).map((error) => `${error.instancePath || '/'} ${error.message ?? ''}`);
  };
}

/** The body of a response as documented: valid against the schema, or empty when no content is documented. */
export async function expectDocumentedBody(
  response: APIResponse,
  content: MediaType | undefined,
  validate: (schema: unknown, body: unknown) => string[],
): Promise<void> {
  if (content === undefined) {
    expect(await response.text(), 'a response documented without content has no body').toBe('');
    return;
  }
  expect(validate(content.schema, await response.json()), 'body matches the documented schema').toEqual([]);
}

/**
 * The structure of an OpenAPI 3.1 document (OpenAPI Specification 3.1, section 4.8), the parts a client generator
 * relies on: version, info, paths of operations with responses, security schemes. The schemas of the components are
 * checked apart, as JSON Schema 2020-12 (openApiProblems).
 */
const OPENAPI_31_STRUCTURE = {
  type: 'object',
  required: ['openapi', 'info'],
  anyOf: [{ required: ['paths'] }, { required: ['components'] }, { required: ['webhooks'] }],
  properties: {
    openapi: { type: 'string', pattern: '^3\\.1\\.\\d+(-.+)?$' },
    info: {
      type: 'object',
      required: ['title', 'version'],
      properties: { title: { type: 'string', minLength: 1 }, version: { type: 'string', minLength: 1 } },
    },
    servers: { type: 'array', items: { type: 'object', required: ['url'], properties: { url: { type: 'string' } } } },
    paths: {
      type: 'object',
      propertyNames: { pattern: '^/' },
      additionalProperties: {
        type: 'object',
        patternProperties: {
          '^(get|put|post|delete|options|head|patch|trace)$': {
            type: 'object',
            required: ['responses'],
            properties: {
              operationId: { type: 'string' },
              responses: {
                type: 'object',
                minProperties: 1,
                propertyNames: { pattern: '^([1-5](\\d\\d|XX)|default)$' },
              },
            },
          },
        },
      },
    },
    components: {
      type: 'object',
      properties: {
        schemas: { type: 'object' },
        securitySchemes: {
          type: 'object',
          additionalProperties: {
            type: 'object',
            required: ['type'],
            properties: { type: { enum: ['apiKey', 'http', 'mutualTLS', 'oauth2', 'openIdConnect'] } },
            if: { properties: { type: { const: 'http' } } },
            then: { required: ['scheme'] },
          },
        },
      },
    },
    security: {
      type: 'array',
      items: { type: 'object', additionalProperties: { type: 'array', items: { type: 'string' } } },
    },
  },
};

/**
 * Why the document is not a valid OpenAPI 3.1 document: its structure, the component schemas that are not valid
 * JSON Schema 2020-12, and the references that lead nowhere. Empty when it is valid.
 */
export function openApiProblems(document: unknown): string[] {
  const ajv = new Ajv2020({ strict: false, allErrors: true });
  addFormats(ajv);
  // A document may leave out its paths or its components, not both.
  type Structure = Omit<OpenApiDocument, 'paths' | 'components'> &
    Partial<Pick<OpenApiDocument, 'paths' | 'components'>>;
  const validateStructure = ajv.compile<Structure>(OPENAPI_31_STRUCTURE);
  if (!validateStructure(document)) {
    return (validateStructure.errors ?? []).map((error) => `${error.instancePath || '/'} ${error.message ?? ''}`);
  }
  const openApi: OpenApiDocument = { ...document, paths: document.paths ?? {}, components: document.components ?? {} };
  const problems: string[] = [];
  const validate = schemaValidator(openApi);
  const schemas: [string, unknown][] = [
    ...Object.entries(openApi.components.schemas ?? {}).map(([name, schema]): [string, unknown] => [
      `#/components/schemas/${name}`,
      schema,
    ]),
    ...operationsOf(openApi).flatMap(({ key, operation }) =>
      Object.entries(operation.responses).flatMap(([status, response]) =>
        Object.entries(response.content ?? {}).map(([mediaType, { schema }]): [string, unknown] => [
          `${key} ${status} ${mediaType}`,
          schema ?? {},
        ]),
      ),
    ),
  ];
  for (const [where, schema] of schemas) {
    try {
      validate(schema, null);
    } catch (error) {
      problems.push(`${where}: ${error instanceof Error ? error.message : String(error)}`);
    }
  }
  return problems;
}

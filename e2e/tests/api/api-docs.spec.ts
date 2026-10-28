import { getJson } from '../../support/api';
import { expect, test } from '../../support/fixtures';
import { API_DOCS, type OpenApiDocument, openApiProblems, operationsOf } from '../../support/openapi';

// The OpenAPI document generated from the code, public on /v3/api-docs (CLAUDE.md: OpenAPI 3 generated from the code,
// routes under /api/v1).
test.describe('OpenAPI document', () => {
  test('is a valid OpenAPI 3.1 document titled "Janaza API"', async ({ request }) => {
    const document = await getJson<OpenApiDocument>(request, API_DOCS);

    expect(openApiProblems(document)).toEqual([]);
    expect(document.openapi).toMatch(/^3\.1\./);
    expect(document.info).toMatchObject({ title: 'Janaza API', version: 'v1', description: expect.any(String) });
  });

  test('declares the Firebase ID token as a bearer JWT', async ({ request }) => {
    const document = await getJson<OpenApiDocument>(request, API_DOCS);

    expect(document.components.securitySchemes?.bearerAuth).toMatchObject({
      type: 'http',
      scheme: 'bearer',
      bearerFormat: 'JWT',
    });
  });

  test('documents only /api/v1 operations', async ({ request }) => {
    const document = await getJson<OpenApiDocument>(request, API_DOCS);

    for (const { key, path } of operationsOf(document)) {
      expect(path, key).toMatch(/^\/api\/v1\//);
    }
  });
});

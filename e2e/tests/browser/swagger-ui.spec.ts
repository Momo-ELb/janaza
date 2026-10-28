import { test as base, expect } from '@playwright/test';

import { fetchOpenApi, operationsOf } from '../../support/openapi';
import { SwaggerUiPage } from '../../support/swagger-ui-page';

const test = base.extend<{ swagger: SwaggerUiPage }>({
  swagger: async ({ page }, use) => {
    await use(new SwaggerUiPage(page));
  },
});

// Swagger UI on /swagger-ui.html, generated from the OpenAPI document. The local and e2e stacks turn it on
// (SPRINGDOC_SWAGGER_UI_ENABLED in infra/compose.yaml); production keeps it off.
test.describe('Swagger UI', () => {
  test('opens on the Janaza API document and lists its operations, without errors', async ({
    page,
    request,
    swagger,
  }) => {
    const operations = operationsOf(await fetchOpenApi(request));
    const errors: string[] = [];
    page.on('pageerror', (error) => errors.push(error.message));
    page.on('console', (message) => {
      if (message.type() === 'error') errors.push(message.text());
    });

    await swagger.goto();

    await expect(page).toHaveURL(/\/swagger-ui\/index\.html/);
    await expect(swagger.title).toContainText('Janaza API');
    await expect(swagger.title).toContainText('v1');
    await expect(swagger.title).toContainText('OAS 3.1');
    await expect(swagger.apiDocsLink).toBeVisible();
    await expect(swagger.operations).toHaveCount(operations.length);
    for (const { method, path, operation } of operations) {
      await expect(swagger.operation(method, path, operation.summary ?? '')).toBeVisible();
    }
    expect(errors).toEqual([]);
  });
});

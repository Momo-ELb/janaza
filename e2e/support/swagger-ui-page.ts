import { expect, type Locator, type Page } from '@playwright/test';

/** Swagger UI as served by springdoc (/swagger-ui.html), located by roles and accessible names. */
export class SwaggerUiPage {
  readonly title: Locator;
  readonly apiDocsLink: Locator;
  /** The summary button of each operation: "GET /api/v1/cemeteries Search cemeteries". */
  readonly operations: Locator;
  readonly tryItOut: Locator;
  readonly execute: Locator;
  /** The live response, once a request was executed. */
  readonly serverResponse: Locator;

  constructor(readonly page: Page) {
    this.title = page.getByRole('heading', { level: 1 });
    this.apiDocsLink = page.getByRole('link', { name: '/v3/api-docs' });
    this.operations = page.getByRole('button', { name: /^(GET|POST|PUT|PATCH|DELETE) \/api\/v1\// });
    this.tryItOut = page.getByRole('button', { name: 'Try it out' });
    this.execute = page.getByRole('button', { name: 'Execute' });
    this.serverResponse = page
      .getByRole('table')
      .filter({ has: page.getByRole('heading', { name: 'Response body' }) })
      .getByRole('row')
      .filter({ has: page.getByRole('heading', { name: 'Response body' }) });
  }

  /** Opens Swagger UI, which production disables: the local stack enables it (SPRINGDOC_SWAGGER_UI_ENABLED). */
  async goto(): Promise<void> {
    const response = await this.page.goto('/swagger-ui.html');
    expect(
      response?.status(),
      'Swagger UI is not served on /swagger-ui.html: run the backend with SPRINGDOC_SWAGGER_UI_ENABLED=true ' +
        '(the default of infra/compose.yaml)',
    ).toBe(200);
  }

  operation(method: string, path: string, summary: string, options: { expanded?: boolean } = {}): Locator {
    return this.page.getByRole('button', {
      name: `${method.toUpperCase()} ${path} ${summary}`,
      exact: true,
      ...options,
    });
  }

  /** The value control of a parameter, in the parameters table of the expanded operation. */
  parameter(name: string): Locator {
    return this.page.getByRole('row', { name: new RegExp(`^${name} `) }).getByRole('combobox');
  }

  /** The URL that Swagger UI called. */
  requestUrl(url: string | RegExp): Locator {
    return this.page.getByText(url, { exact: true });
  }
}

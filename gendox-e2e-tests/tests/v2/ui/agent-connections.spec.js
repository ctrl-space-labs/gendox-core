const { test, expect } = require('../../../support/workspace');
const { sessionOf } = require('../../../support/login');
const { inProject } = require('../../../support/app');

test.use({ storageState: sessionOf('testUser1') });

test('Gmail consent returns from the callback with no agent grants selected by default', async ({ page, workspace: w }) => {
    await page.goto(inProject(w, 'connectors'));
    const callback = new URL('/google-callback/', page.url()).href;
    const url = 'https://accounts.google.com/o/oauth2/v2/auth?' + new URLSearchParams({ state: 'example-state', redirect_uri: callback });
    let completed;
    await page.route('**/connections/gmail/authorize', route => route.fulfill({ json: { url } }));
    await page.context().route('https://accounts.google.com/**', route => route.fulfill({
        contentType: 'text/html',
        body: `<script>location.replace("${callback}?code=example-code&state=example-state")</script>`
    }));
    await page.route('**/connections/gmail/complete', route => {
        completed = route.request().postDataJSON();
        return route.fulfill({ json: {} });
    });
    await page.getByRole('button', { name: 'Connect account' }).click();
    const dialog = page.getByRole('dialog');
    await expect(dialog.getByText('Agents with access · 0 selected')).toBeVisible();
    await dialog.getByRole('button', { name: 'Continue with Google' }).click();
    await expect(dialog).toHaveCount(0);
    expect(completed).toEqual({ code: 'example-code', state: 'example-state', projectIds: [] });
});

test('agent MCP connection selects tools and clears an old catalog when the endpoint changes', async ({ page, workspace: w }) => {
    let saved;
    await page.route('**/connections/discover', route => route.fulfill({ json: [{ name: 'lookup' }, { name: 'write' }] }));
    await page.route('**/connections/work', route => {
        saved = route.request().postDataJSON();
        return route.fulfill({ json: {} });
    });
    await page.goto(inProject(w, 'agent-tools'));
    await page.getByRole('button', { name: 'Connect account' }).click();
    const dialog = page.getByRole('dialog');
    await dialog.getByText('MCP server', { exact: true }).click();
    await dialog.getByLabel('Connection name').fill('work');
    const endpoint = dialog.getByLabel('Registered HTTPS endpoint');
    await endpoint.fill('https://example.invalid/mcp');
    const discover = dialog.getByRole('button', { name: 'Discover tools' });
    await discover.click();
    await dialog.getByLabel('lookup').check();
    const save = dialog.getByRole('button', { name: 'Save connection' });
    await expect(save).toBeEnabled();
    await endpoint.fill('https://other.invalid/mcp');
    await expect(save).toBeDisabled();
    await discover.click();
    await dialog.getByLabel('lookup').check();
    await save.click();
    await expect(dialog).toHaveCount(0);
    expect(saved).toMatchObject({ tools: ['lookup'], projectIds: [], endpoint: 'https://other.invalid/mcp' });
});

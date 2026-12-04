const { test, expect } = require('../../support/workspace');
const { call, json, orgPath, complete } = require('../../support/domain');

// The daily usage summary is filled from the audit log queue every few seconds.
test.describe('Usage', { tag: '@p1' }, () => {
    test('a chat shows in the usage of its organization, by day, agent and model', async ({ api, workspace: w }) => {
        await complete(api, w, 'Say hello');

        let rows;
        await expect.poll(async () => {
            rows = await json(await call(api, w, 'get', `${orgPath(w)}/usage`));
            return rows.filter(r => r.projectId === w.projectId).reduce((sum, r) => sum + r.modelCalls, 0);
        }, { timeout: 30_000 }).toBeGreaterThan(0);

        const row = rows.find(r => r.projectId === w.projectId && r.model);
        expect(row.date).toMatch(/^\d{4}-\d{2}-\d{2}$/);
        expect(row.outputTokens).toBeGreaterThan(0);
    });

    test('a range backwards is refused', async ({ api, workspace: w }) => {
        const response = await call(api, w, 'get', `${orgPath(w)}/usage?from=2026-12-05&to=2026-12-01`);
        expect(response.status()).toBe(400);
    });
});

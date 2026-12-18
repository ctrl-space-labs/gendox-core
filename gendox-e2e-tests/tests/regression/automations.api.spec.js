const config = require('../../tests.config');
const { test, expect } = require('../../support/workspace');
const { call, ok, json, projectPath, messages } = require('../../support/domain');

test('automation schedules, deduplicates events, waits for approval and runs without a browser', async ({ api, workspace: w }) => {
    const path = projectPath(w) + '/automations';
    const project = await json(await call(api, w, 'get', projectPath(w)));
    project.projectAgent.webSearchProvider = 'MOCK';
    project.projectAgent.aiTools = [{ type: 'function', execution: 'ACTION', requiresApproval: true,
        jsonSchema: JSON.stringify({ name: 'web_search', description: 'Search', parameters: { type: 'object' } }) }];
    await ok(await call(api, w, 'put', projectPath(w), project));
    const definition = { name: 'Morning', prompt: 'Please search the web for gendox', cron: '0 0 9 * * MON-FRI', zone: 'Europe/Athens' };
    const a = await json(await call(api, w, 'post', path, definition));
    const url = path + '/' + a.id;
    const event = () => api.post(config.gendox.contextPath + url + '/runs', {
        headers: { Authorization: 'Bearer ' + w.ownerToken, 'Idempotency-Key': 'first' }
    });
    try {
        expect(Date.parse(a.nextRun)).toBeGreaterThan(Date.now());
        const first = await json(await event());
        expect(await json(await event())).toEqual(first);
        const history = () => call(api, w, 'get', url + '/runs').then(json);
        await expect.poll(async () => (await history())[0]?.status, { timeout: 30000 }).toBe('WAITING_FOR_TOOLS');
        const runs = await history();
        expect(runs).toHaveLength(1);
        const { threadId } = runs[0];
        const waiting = await json(await call(api, w, 'get', '/threads/' + threadId + '/completion-status'));
        expect(waiting.pendingCalls[0].name).toBe('web_search');
        await ok(await call(api, w, 'post', '/messages/completions?projectId=' + w.projectId, {
            role: 'tool', threadId, toolCallId: waiting.pendingCalls[0].id, value: '{"approved":true}'
        }));
        expect((await messages(api, w, threadId)).filter(m => m.role === 'tool' && m.name === 'web_search')).toHaveLength(1);
        await ok(await call(api, w, 'patch', url, { enabled: false }));
        expect((await event()).status()).toBe(400);
    } finally {
        await ok(await call(api, w, 'delete', url));
    }
});

test('clock dispatches a scheduled run into a new thread', async ({ api, workspace: w }) => {
    test.setTimeout(100000);
    const path = projectPath(w) + '/automations';
    const a = await json(await call(api, w, 'post', path, {
        name: 'Morning briefing', prompt: 'What do I need to know for today?', cron: '0 * * * * *', zone: 'Europe/Athens'
    }));
    const url = path + '/' + a.id;
    try {
        const history = () => call(api, w, 'get', url + '/runs').then(json);
        await expect.poll(async () => (await history())[0]?.status, { timeout: 80000, intervals: [2000] }).toBe('COMPLETED');
        const [{ threadId }] = await history();
        expect((await messages(api, w, threadId)).at(-1).role).toBe('assistant');
    } finally {
        await ok(await call(api, w, 'delete', url));
    }
});

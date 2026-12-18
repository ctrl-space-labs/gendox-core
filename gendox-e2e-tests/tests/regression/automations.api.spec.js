const config = require('../../tests.config');
const { test, expect, tokenFor, userIdOf } = require('../../support/workspace');
const { call, ok, json, projectPath, messages } = require('../../support/domain');

test('automation schedules, deduplicates events, waits for approval and runs without a browser', async ({ api, workspace: w }) => {
    const path = projectPath(w) + '/automations';
    const project = await json(await call(api, w, 'get', projectPath(w)));
    project.projectAgent.webSearchProvider = 'MOCK';
    project.projectAgent.aiTools = [{ type: 'function', execution: 'ACTION', requiresApproval: true,
        jsonSchema: JSON.stringify({ name: 'web_search', description: 'Search', parameters: { type: 'object' } }) }];
    await ok(await call(api, w, 'put', projectPath(w), project));
    const definition = { name: 'Morning', prompt: 'Please search the web for gendox', cron: '0 0 9 * * MON-FRI' };
    const a = await json(await call(api, w, 'post', path, definition));
    const url = path + '/' + a.id;
    const event = () => api.post(config.gendox.contextPath + url + '/runs', {
        headers: { Authorization: 'Bearer ' + w.ownerToken, 'Idempotency-Key': 'first' }
    });
    try {
        expect(a.ownerId).toBe(await userIdOf(api, w.owner));
        expect((await json(await call(api, w, 'get', path))).map(row => row.id)).toContain(a.id);
        const foreign = url.replace(w.organizationId, '00000000-0000-0000-0000-000000000001');
        expect((await call(api, w, 'get', foreign + '/runs')).status()).toBe(403);
        expect(a).not.toHaveProperty('zone');
        expect(new Date(a.nextRun).getUTCHours()).toBe(9);
        expect(Date.parse(a.nextRun)).toBeGreaterThan(Date.now());
        const first = await json(await event());
        expect(await json(await event())).toEqual(first);
        const history = () => call(api, w, 'get', url + '/runs').then(json);
        await expect.poll(async () => (await history())[0]?.status, { timeout: 30000 }).toBe('WAITING_FOR_TOOLS');
        const runs = await history();
        expect(runs).toHaveLength(1);
        const { threadId } = runs[0];
        const threads = await json(await call(api, w, 'get', '/threads?projectIdIn=' + w.projectId + '&size=100'));
        expect(threads.content.map(t => t.id)).toContain(threadId);
        const prompt = (await messages(api, w, threadId)).find(m => m.role === 'user');
        expect(prompt.value).toBe(definition.prompt);
        const outsider = await tokenFor(api, 'outsider');
        expect((await call(api, w, 'get', '/threads/' + threadId + '/messages', undefined, outsider)).status()).toBe(404);
        expect([403, 404]).toContain((await call(api, w, 'get', url + '/runs', undefined, outsider)).status());
        const waiting = await json(await call(api, w, 'get', '/threads/' + threadId + '/completion-status'));
        expect(waiting.pendingCalls[0].name).toBe('web_search');
        await ok(await call(api, w, 'post', '/messages/completions?projectId=' + w.projectId, {
            role: 'tool', threadId, toolCallId: waiting.pendingCalls[0].id, value: '{"approved":true}'
        }));
        expect((await messages(api, w, threadId)).filter(m => m.role === 'tool' && m.name === 'web_search')).toHaveLength(1);
        await ok(await call(api, w, 'patch', url, { enabled: false }));
        expect((await event()).status()).toBe(400);
        await ok(await call(api, w, 'patch', url, { enabled: true }));
        const resumed = (await json(await call(api, w, 'get', path))).find(row => row.id === a.id);
        expect(resumed.enabled).toBe(true);
        expect(new Date(resumed.nextRun).getUTCHours()).toBe(9);
    } finally {
        await ok(await call(api, w, 'delete', url));
    }
});

test('clock dispatches a scheduled run into a new thread', async ({ api, workspace: w }) => {
    test.setTimeout(100000);
    const path = projectPath(w) + '/automations';
    const a = await json(await call(api, w, 'post', path, {
        name: 'Morning briefing', prompt: 'What do I need to know for today?', cron: '0 * * * * *'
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

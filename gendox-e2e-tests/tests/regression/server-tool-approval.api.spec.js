const { test, expect } = require('../../support/workspace');
const { call, ok, json, projectPath, complete, messages } = require('../../support/domain');

// web_search set to ask first waits for the user; allowed it runs, declined it does not.
// The mock model calls web_search when asked to search the web; the MOCK provider makes up results.
const askFirst = async (api, w) => {
    const project = await json(await call(api, w, 'get', projectPath(w)));
    project.projectAgent.webSearchProvider = 'MOCK';
    project.projectAgent.aiTools = [{
        type: 'function', execution: 'ACTION', requiresApproval: true,
        jsonSchema: JSON.stringify({ name: 'web_search', description: 'Search the web', parameters: { type: 'object', properties: { query: { type: 'string' } } } }),
    }];
    await ok(await call(api, w, 'put', projectPath(w), project));
};
const answerCall = (api, w, threadId, toolCallId, value) =>
    call(api, w, 'post', `/messages/completions?projectId=${w.projectId}`, { role: 'tool', threadId, toolCallId, value });
const waitingSearch = async (api, w) => {
    const first = await complete(api, w, 'Please search the web for gendox', { clientToolResults: true });
    expect(first.status).toBe('WAITING_FOR_TOOLS');
    const call_ = first.messages.flatMap(m => m.toolCalls || []).find(c => c.function.name === 'web_search');
    expect(call_).toBeTruthy();
    // nothing ran yet
    expect((await messages(api, w, first.threadId)).filter(m => m.role === 'tool' && m.name === 'web_search')).toEqual([]);
    return { threadId: first.threadId, callId: call_.id };
};

test.describe('Approval of a tool Gendox runs', { tag: '@p1' }, () => {
    test('an allowed web search runs when the turn resumes', async ({ api, workspace: w }) => {
        await askFirst(api, w);
        const { threadId, callId } = await waitingSearch(api, w);

        await ok(await answerCall(api, w, threadId, callId, '{"approved":true}'));

        const results = (await messages(api, w, threadId)).filter(m => m.role === 'tool' && m.toolCallId === callId);
        expect(results).toHaveLength(1);
        expect(JSON.parse(results[0].value).results[0].url).toMatch(/^https:\/\/example\.com\/mock-search\//);
    });

    test('a new question cancels the previous approval and ignores a late decision', async ({ api, workspace: w }) => {
        await askFirst(api, w);
        const { threadId, callId } = await waitingSearch(api, w);

        const next = await complete(api, w, 'Just say hello', { threadId, clientToolResults: true });
        expect(next.status).not.toBe('WAITING_FOR_TOOLS');
        const late = await answerCall(api, w, threadId, callId, '{"approved":true}');
        expect(late.status()).toBe(202);
        expect(await json(late)).toMatchObject({ status: 'IDLE', pendingCalls: [] });
        const results = (await messages(api, w, threadId)).filter(m => m.role === 'tool' && m.toolCallId === callId);
        expect(results.map(m => JSON.parse(m.value).error)).toEqual(['CLIENT_TOOL_CANCELLED']);
    });

    test('a declined web search does not run', async ({ api, workspace: w }) => {
        await askFirst(api, w);
        const { threadId, callId } = await waitingSearch(api, w);

        await ok(await answerCall(api, w, threadId, callId, '{"declined":true,"message":"The user did not allow this tool call. Nothing ran."}'));

        const results = (await messages(api, w, threadId)).filter(m => m.role === 'tool' && m.toolCallId === callId);
        expect(results.map(m => JSON.parse(m.value).declined)).toEqual([true]);
    });
});

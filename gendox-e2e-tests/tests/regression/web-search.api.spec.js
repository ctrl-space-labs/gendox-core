const { test, expect } = require('../../support/workspace');
const { call, ok, json, orgPath, projectPath, complete, messages } = require('../../support/domain');

// The mock model calls web_search when the question says "search the web" and the tool is offered;
// the MOCK search provider answers with made-up results, with no key and no cost.
const useProvider = async (api, w, changes) => {
    const project = await json(await call(api, w, 'get', projectPath(w)));
    Object.assign(project.projectAgent, changes);
    return call(api, w, 'put', projectPath(w), project);
};
const webSearches = async (api, w, threadId) =>
    (await messages(api, w, threadId)).filter(m => m.role === 'tool' && m.name === 'web_search');

test.describe('Web search', { tag: '@p1' }, () => {
    test('an agent has web search on with Perplexity by default and searches with its provider', async ({ api, workspace: w }) => {
        const agent = (await json(await call(api, w, 'get', projectPath(w)))).projectAgent;
        expect(agent.webSearchEnabled).toBe(true);
        expect(agent.webSearchProvider).toBe('PERPLEXITY');

        await ok(await useProvider(api, w, { webSearchProvider: 'MOCK' }));
        const answer = await complete(api, w, 'Please search the web for gendox');
        const [search] = await webSearches(api, w, answer.threadId);
        expect(JSON.parse(search.value).results[0].url).toMatch(/^https:\/\/example\.com\/mock-search\/1/);
    });

    test('no web search when it is off, or in the widget', async ({ api, workspace: w }) => {
        await ok(await useProvider(api, w, { webSearchProvider: 'MOCK', webSearchEnabled: false }));
        const off = await complete(api, w, 'Please search the web for gendox');
        expect(await webSearches(api, w, off.threadId)).toEqual([]);

        await ok(await useProvider(api, w, { webSearchEnabled: true }));
        const widget = await complete(api, w, 'Please search the web for gendox', {
            localContexts: [{ contextType: 'GENDOX_WIDGET', value: '{"source":"gendox-widget"}' }],
        });
        expect(await webSearches(api, w, widget.threadId)).toEqual([]);
    });

    test('an unknown provider is refused, and an organization can add its own Perplexity key', async ({ api, workspace: w }) => {
        expect((await useProvider(api, w, { webSearchProvider: 'NOPE' })).status()).toBe(400);

        const path = `${orgPath(w)}/connectors/WEB_SEARCH_PERPLEXITY`;
        await ok(await call(api, w, 'put', path, { isActive: false, config: { apiKey: 'e2e-dummy-key-never-sent-to-provider' } }));
        await ok(await call(api, w, 'delete', path));
    });
});

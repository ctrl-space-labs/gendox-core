const { test, expect } = require('../../support/workspace');
const { call, ok, json, orgPath, projectPath } = require('../../support/domain');

test('named connections stay separate from legacy connectors and project changes respect scope', async ({ api, workspace: w }) => {
    const org = orgPath(w) + '/connections';
    const project = projectPath(w) + '/connections';
    const legacy = orgPath(w) + '/connectors';
    const skills = await json(await call(api, w, 'get', '/skills'));
    expect(skills.map(skill => skill.name)).toContain('morning-briefing');
    const before = await json(await call(api, w, 'get', legacy));
    const list = path => call(api, w, 'get', path).then(json);
    const disable = path => call(api, w, 'put', path + '/morning', { enabled: false }).then(json);
    const remove = path => call(api, w, 'delete', path + '/morning').then(ok);
    try {
        expect((await disable(org)).enabled).toBe(false);
        await ok(await call(api, w, 'put', org + '/second', { enabled: false }));
        expect((await list(org)).map(row => row.name).sort()).toEqual(['morning', 'second']);
        await ok(await call(api, w, 'delete', org + '/second'));
        expect((await disable(project)).projectId).toBe(w.projectId);
        await disable(project);
        expect((await call(api, w, 'post', project + '/morning/use-organization')).status()).toBe(400);
        expect((await call(api, w, 'put', legacy + '/AGENT_CONNECTION', { config: {} })).status()).toBe(400);
        expect(await list(project)).toHaveLength(1);
        const review = await list(project + '/member-access');
        expect(review.services).toEqual([]);
        expect((await call(api, w, 'get', project.replace(w.organizationId, '00000000-0000-0000-0000-000000000001') + '/member-access')).status()).toBe(403);
        expect((await call(api, w, 'post', projectPath(w) + '/members?connectionReview=stale', [w.projectId])).status()).toBe(409);
        expect(await list(legacy)).toEqual(before);
        expect((await list(org))[0]).not.toHaveProperty('config');
        await remove(project);
        expect(await list(project)).toHaveLength(0);
        expect(await list(org)).toHaveLength(1);
        const foreign = project.replace(w.organizationId, '00000000-0000-0000-0000-000000000001');
        expect((await call(api, w, 'get', foreign)).status()).toBe(403);
        const unknown = await call(api, w, 'post', org + '/discover', { endpoint: 'https://example.invalid/mcp' });
        expect(unknown.status()).toBe(400);
    } finally {
        await remove(project);
        await remove(org);
    }
});

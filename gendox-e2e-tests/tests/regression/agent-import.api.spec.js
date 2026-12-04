const config = require('../../tests.config');
const { test, expect, ensureAccess } = require('../../support/workspace');
const { call, ok, json, orgPath, projectPath } = require('../../support/domain');

// A new agent from an exported definition file, as JSON or YAML.
const create = (api, w, body, contentType) =>
    api.post(`${config.gendox.contextPath}${orgPath(w)}/projects/definition`, {
        headers: { Authorization: `Bearer ${w.ownerToken}`, 'Content-Type': contentType },
        data: body,
    });
const definitionOf = async (api, w, projectId) => {
    await ensureAccess(api, w.ownerToken, w.organizationId, projectId);
    return json(await call(api, w, 'get', `${orgPath(w)}/projects/${projectId}/definition`));
};

test.describe('Agent import', { tag: '@p1' }, () => {
    test('an exported agent comes back as a new agent with the same setup', async ({ api, workspace: w }) => {
        const yaml = await (await ok(await api.get(`${config.gendox.contextPath}${projectPath(w)}/definition`, {
            headers: { Authorization: `Bearer ${w.ownerToken}`, Accept: 'application/yaml' },
        }))).text();
        const source = await definitionOf(api, w, w.projectId);

        const created = await json(await create(api, w, yaml.replace(`name: ${source.name}`, 'name: Imported copy'), 'application/yaml'));

        const copy = await definitionOf(api, w, created.id);
        expect(copy.name).toBe('Imported copy');
        expect({ ...copy, name: source.name, settings: { ...copy.settings, moderationCheck: source.settings.moderationCheck } })
            .toEqual(source);
    });

    test('tools and skills are created; an unknown model or version is refused', async ({ api, workspace: w }) => {
        const definition = {
            formatVersion: 1, name: 'From a file',
            tools: [{ execution: 'CLIENT', schema: { name: 'pick_file', description: 'Pick a file' } }],
            skills: [{ name: 'briefing', content: '---\nname: briefing\ndescription: Write a short briefing\n---\n\nFive lines.\n' }],
        };
        const created = await json(await create(api, w, JSON.stringify(definition), 'application/json'));
        const copy = await definitionOf(api, w, created.id);
        expect(copy.tools.map(t => [t.schema.name, t.execution])).toEqual([['pick_file', 'CLIENT']]);
        expect(copy.skills.map(s => s.name)).toEqual(['briefing']);

        const unknownModel = await create(api, w, JSON.stringify({ ...definition, name: 'No such model', models: { completion: 'NO_SUCH_MODEL' } }), 'application/json');
        expect(unknownModel.status()).toBe(404);
        const projects = await json(await call(api, w, 'get', `${orgPath(w)}/projects`));
        expect(projects.content.map(p => p.name)).not.toContain('No such model');

        const later = await create(api, w, JSON.stringify({ formatVersion: 2, name: 'Too new' }), 'application/json');
        expect(later.status()).toBe(400);
        expect(await later.text()).toContain('formatVersion');
    });
});

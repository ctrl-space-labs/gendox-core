const { test, expect } = require('../../../support/workspace');
const { sessionOf } = require('../../../support/login');
const { inProject } = require('../../../support/app');
const { openChat } = require('../../../support/v2/app');
const { call, ok, json, projectPath } = require('../../../support/domain');

test.use({ storageState: sessionOf('testUser1') });

const skillText = name => `---\nname: ${name}\ndescription: Use when testing ${name}.\n---\n# ${name}\n`;
const getProject = async (api, w) => json(await call(api, w, 'get', projectPath(w)));
const skillNames = async (api, w) => (await getProject(api, w)).projectAgent.agentSkills.map(s => s.name).sort();

test('a skill the agent writes shows its text, and is saved after Allow', async ({ page, api, workspace: w }) => {
    const project = await getProject(api, w);
    project.projectAgent.privateAgent = true;
    await ok(await call(api, w, 'put', projectPath(w), project));

    await openChat(page, w);
    await page.getByRole('textbox', { name: 'Message', exact: true }).fill('Please write a skill');
    await page.getByRole('button', { name: 'Send', exact: true }).click();

    const card = page.getByRole('region', { name: 'Write skill?' });
    await expect(card).toContainText('name: mock-skill');
    expect(await skillNames(api, w)).toEqual([]);
    await card.getByRole('button', { name: 'Allow', exact: true }).click();
    await expect.poll(() => skillNames(api, w)).toEqual(['mock-skill']);
});

test('settings pages that were already open keep a skill written meanwhile', async ({ page, context, api, workspace: w }) => {
    await page.goto(inProject(w, 'agent-skills'));
    await expect(page.getByText('No skills yet', { exact: true })).toBeVisible();
    const behavior = await context.newPage();
    await behavior.goto(inProject(w, 'agent-behavior'));
    const instructions = behavior.locator('textarea.instr');
    await expect(instructions).toBeEnabled();

    const project = await getProject(api, w);
    project.projectAgent.agentSkills = [{ content: skillText('from-chat') }];
    await ok(await call(api, w, 'put', projectPath(w), project));

    await instructions.fill('Answer briefly.');
    await behavior.getByRole('button', { name: /^Save/ }).click();
    await expect.poll(async () => (await getProject(api, w)).projectAgent.agentBehavior).toBe('Answer briefly.');
    expect(await skillNames(api, w)).toEqual(['from-chat']);

    await page.getByRole('button', { name: 'New skill', exact: true }).click();
    const dialog = page.getByRole('dialog');
    await dialog.getByRole('textbox').fill(skillText('by-hand'));
    await dialog.getByRole('button', { name: 'Save', exact: true }).click();
    await expect(dialog).toHaveCount(0);
    expect(await skillNames(api, w)).toEqual(['by-hand', 'from-chat']);
    await expect(page.getByText('from-chat', { exact: true })).toBeVisible();
});

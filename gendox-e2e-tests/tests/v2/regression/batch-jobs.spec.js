const path = require('path');
const { test, expect } = require('../../../support/workspace');
const { sessionOf } = require('../../../support/login');
const { inProject, apiResponse, expectOk } = require('../../../support/app');
const { call, json, createTask, node, projectPath, taskPath, upload } = require('../../../support/domain');

test.use({ storageState: sessionOf('testUser1'), viewport: { width: 1440, height: 980 } });

const fixture = file => path.resolve(__dirname, '../../../fixtures/formats', file);
const button = (scope, name) => scope.getByRole('button', { name, exact: true });

async function addDocument(api, w, task, file, split = false) {
    const doc = await upload(api, w, fixture(file), split);
    return node(api, w, task.id, 'DOCUMENT', { documentMetadata: { documentTitle: doc.title } }, { documentId: doc.id });
}

// Identical mock responses can hide an unintended replacement. Compare the saved answer IDs.
async function answers(api, w, task, document) {
    const nodes = await json(await call(api, w, 'get', taskPath(w, task.id) + '/task-nodes?size=100'));
    const rows = nodes.content.filter(n => n.nodeType.name === 'ANSWER' && n.nodeValue.nodeDocumentId === document.id);
    const result = Object.fromEntries(rows.map(n => [n.nodeValue.order ?? n.nodeValue.nodeQuestionId, n.id]));
    expect(Object.keys(result)).toHaveLength(rows.length);
    return result;
}

async function confirmRun(page, action, result = 'Digitizing finished') {
    const submitted = apiResponse(page, 'POST', /\/execute$/);
    await button(page.getByRole('dialog'), action).click();
    await expectOk(await submitted);
    const stop = button(page, 'Stop');
    await expect(stop).toBeVisible();
    await expect(stop).toBeHidden({ timeout: 45000 });
    await expect(page.getByText(result).last()).toBeVisible();
}

async function editPages(page, first, last, structure) {
    await page.getByRole('button', { name: /^Instructions/ }).click();
    if (first === null) {
        await page.getByRole('radio', { name: /All .*pages/ }).check();
    } else {
        await page.getByRole('radio', { name: 'Only' }).check();
        await page.getByLabel('First page').fill(String(first));
        await page.getByLabel('Last page').fill(String(last));
    }
    if (structure !== undefined) await page.getByLabel('Output structure').fill(structure);
    const saved = apiResponse(page, 'PUT', /\/task-nodes$/);
    await button(page, 'Save').click();
    await expectOk(await saved);
    await expect(button(page, 'Discard changes')).toBeDisabled();
    await page.getByRole('button', { name: /^Result/ }).click();
}

test('digitization keeps completed pages across range changes and regenerates only the selection', async ({ page, api, workspace: w }) => {
    test.setTimeout(120000);
    const task = await createTask(api, w, 'DOCUMENT_DIGITIZATION');
    const book = await addDocument(api, w, task, 'five-pages.pdf');
    const other = await addDocument(api, w, task, 'sample.pdf');
    const saved = () => answers(api, w, task, book);
    await page.goto(inProject(w, 'tasks/document-digitization') + '&taskId=' + task.id);
    await page.getByText('five-pages', { exact: true }).click();
    await editPages(page, 2, 3);
    await page.getByRole('checkbox', { name: 'Select five-pages' }).check();
    await button(page, 'Digitize selected (1)').click();
    await confirmRun(page, 'Digitize');
    const first = await saved();
    expect(Object.keys(first)).toEqual(['2', '3']);
    expect(await answers(api, w, task, other)).toEqual({});
    await expect(page.getByTitle('Page 2: digitized')).toBeVisible();

    await button(page, 'Digitize missing pages').last().click();
    await expect(page.getByRole('dialog')).toContainText('pages 2–3');
    await button(page.getByRole('dialog'), 'Cancel').click();

    await editPages(page, 3, 5);
    await button(page, 'Digitize missing pages').first().click();
    await confirmRun(page, 'Digitize');
    const expanded = await saved();
    expect(expanded).toEqual({ ...first, 4: expect.any(String), 5: expect.any(String) });
    const untouched = await answers(api, w, task, other);
    expect(untouched).toEqual({ 1: expect.any(String) });

    await editPages(page, 3, 3);
    await page.getByRole('checkbox', { name: 'Select five-pages' }).check();
    await page.getByTitle('More ways to digitize').first().click();
    await page.getByText('Digitize the selected again', { exact: true }).click();
    await confirmRun(page, 'Digitize again');
    const replaced = await saved();
    expect(replaced).toEqual({ ...expanded, 3: expect.any(String) });
    expect(replaced[3]).not.toBe(expanded[3]);
    expect(await answers(api, w, task, other)).toEqual(untouched);

    await editPages(page, null, null);
    await button(page, 'Digitize missing pages').last().click();
    await confirmRun(page, 'Digitize');
    const full = await saved();
    expect(full).toEqual({ ...replaced, 1: expect.any(String) });
    await button(page, 'Digitize missing pages').first().click();
    await confirmRun(page, 'Digitize');
    expect(await saved()).toEqual(full);

    await page.getByTitle('More ways to digitize').first().click();
    await page.getByText('Digitize everything again', { exact: true }).click();
    await confirmRun(page, 'Digitize all');
    const all = await saved();
    expect(Object.keys(all)).toEqual(Object.keys(full));
    for (const n of Object.keys(full)) expect(all[n]).not.toBe(full[n]);
    const regenerated = await answers(api, w, task, other);
    expect(regenerated).toEqual({ 1: expect.any(String) });
    expect(regenerated[1]).not.toBe(untouched[1]);

    await editPages(page, 4, '');
    await button(page, 'Digitize again').click();
    await expect(page.getByRole('dialog')).toContainText('pages 4–5');
    await confirmRun(page, 'Digitize again');
    const tail = await saved();
    expect(tail).toEqual({ ...all, 4: expect.any(String), 5: expect.any(String) });
    expect(tail[4]).not.toBe(all[4]);
    expect(tail[5]).not.toBe(all[5]);
    expect(await answers(api, w, task, other)).toEqual(regenerated);
});

test('failed regeneration clears only the requested page and retry fills that gap', async ({ page, api, workspace: w }) => {
    const task = await createTask(api, w, 'DOCUMENT_DIGITIZATION');
    const book = await addDocument(api, w, task, 'five-pages.pdf');
    const saved = () => answers(api, w, task, book);
    await page.goto(inProject(w, 'tasks/document-digitization') + '&taskId=' + task.id);
    await page.getByText('five-pages', { exact: true }).click();
    await page.getByRole('radio', { name: 'Only' }).check();
    await page.getByLabel('First page').fill('4');
    await page.getByLabel('Last page').fill('2');
    await expect(button(page, 'Save')).toBeDisabled();
    await page.getByLabel('Last page').fill('6');
    await expect(button(page, 'Save')).toBeDisabled();
    await button(page, 'Discard changes').click();
    await button(page, 'Digitize missing pages').last().click();
    await confirmRun(page, 'Digitize');
    const before = await saved();
    expect(Object.keys(before)).toEqual(['1', '2', '3', '4', '5']);

    await editPages(page, 2, 2, '{broken json');
    await button(page, 'Digitize again').click();
    await confirmRun(page, 'Digitize again', /Digitization was incomplete/);
    const kept = { ...before };
    delete kept[2];
    expect(await saved()).toEqual(kept);
    await expect(page.getByTitle('Page 2: not digitized')).toBeVisible();

    await editPages(page, 2, 2, '');
    await button(page, 'Digitize missing pages').last().click();
    await confirmRun(page, 'Digitize');
    const after = await saved();
    expect(after).toEqual({ ...kept, 2: expect.any(String) });
    expect(after[2]).not.toBe(before[2]);
    await expect(page.getByTitle('Page 2: digitized')).toBeVisible();
    await page.reload();
    await expect(page.getByTitle('Page 2: digitized')).toBeVisible();
    const csv = page.waitForEvent('download');
    await button(page, 'CSV').click();
    expect((await csv).suggestedFilename()).toMatch(/\.csv$/);
});

test('Insights generates missing answers and replaces only selected rows', async ({ page, api, workspace: w }) => {
    const task = await createTask(api, w);
    const first = await addDocument(api, w, task, 'sample.pdf', true);
    const other = await addDocument(api, w, task, 'five-pages.pdf', true);
    await node(api, w, task.id, 'QUESTION', {
        questionTitle: 'Method', message: 'Describe the method', order: 1,
        insightConfig: { version: 1, answerMode: 'GENERATED_TEXT' },
    });
    await page.goto(inProject(w, 'tasks/document-insights') + '&taskId=' + task.id);
    const select = page.getByRole('checkbox', { name: 'Select sample', exact: true });
    await select.check();
    await button(page, 'Generate selected (1)').click();
    await confirmRun(page, 'Generate', 'Answers generated');
    const original = await answers(api, w, task, first);
    expect(Object.values(original)).toHaveLength(1);
    expect(await answers(api, w, task, other)).toEqual({});
    await button(page, 'Generate missing').click();
    await confirmRun(page, 'Generate', 'Answers generated');
    const untouched = await answers(api, w, task, other);
    expect(Object.values(untouched)).toHaveLength(1);
    expect(await answers(api, w, task, first)).toEqual(original);
    await select.check();
    await page.getByTitle('More ways to generate').click();
    await page.getByText('Regenerate the selected rows').click();
    await confirmRun(page, 'Regenerate', 'Answers generated');
    const regenerated = await answers(api, w, task, first);
    expect(Object.values(regenerated)).toHaveLength(1);
    expect(regenerated).not.toEqual(original);
    expect(await answers(api, w, task, other)).toEqual(untouched);
});

test('a corrupt PDF page stays missing while the other pages survive a retry', async ({ page, api, workspace: w }) => {
    const project = await json(await call(api, w, 'get', projectPath(w)));
    const task = await json(await call(api, w, 'post', taskPath(w), {
        projectId: w.projectId, type: 'DOCUMENT_DIGITIZATION', title: 'Scanned pages',
        completionModel: project.projectAgent.completionModel, maxToken: 700, temperature: 0.1, topP: 1,
        usePageText: false, usePrintedPage: true,
    }));
    const book = await addDocument(api, w, task, 'corrupt-image-page.pdf');
    const other = await addDocument(api, w, task, 'sample.pdf');
    await page.goto(inProject(w, 'tasks/document-digitization') + '&taskId=' + task.id);
    await button(page, 'Digitize missing pages').click();
    await confirmRun(page, 'Digitize', /Digitization was incomplete/);
    const original = await answers(api, w, task, book);
    expect(Object.keys(original)).toEqual(['1', '3']);
    expect(Object.keys(await answers(api, w, task, other))).toEqual(['1']);
    await page.getByText('corrupt-image-page', { exact: true }).click();
    await expect(page.getByTitle('Page 2: not digitized')).toBeVisible();
    await expect(page.getByTitle('Page 3: digitized')).toBeVisible();
    await button(page, 'Digitize missing pages').last().click();
    await confirmRun(page, 'Digitize', /Digitization was incomplete/);
    expect(await answers(api, w, task, book)).toEqual(original);
});

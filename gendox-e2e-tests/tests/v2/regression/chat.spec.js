const fs = require('fs');
const { test, expect } = require('../../../support/workspace');
const { sessionOf } = require('../../../support/login');
const { apiResponse, expectOk, inProject, textFile } = require('../../../support/app');
const { openChat, send, mockAnswer } = require('../../../support/v2/app');
const { complete, messages, upload } = require('../../../support/domain');
const embeddings = require('../../../page-objects/apis/embeddingsProject');

// a one-pixel image
const PNG = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==';

test.use({ storageState: sessionOf('testUser1') });
test.describe('V2 conversation regression', { tag: '@p1' }, () => {
    test('the latest model input count survives a reload in this browser', async ({ page, api, workspace: w }) => {
        await openChat(page, w);
        const meter = page.getByRole('button', { name: /Context usage/ });
        const count = page.getByRole('tooltip').filter({ hasText: 'input tokens' });
        await expect(meter).toHaveCount(0);
        await send(page, 'Tell me a story.', 1);
        await meter.hover();
        await expect(count).toContainText('1M input tokens');
        await expect(count).not.toContainText('Click to insert');
        const first = await count.textContent();
        await send(page, 'Continue.', 2);
        await meter.hover();
        await expect(count).not.toHaveText(first);
        const latest = await count.textContent();
        await page.reload();
        await expect(mockAnswer(page)).toHaveCount(2);
        await meter.hover();
        await expect(count).toHaveText(latest);

        const threadId = page.url().split('#/chat/')[1];
        expect((await messages(api, w, threadId)).some(m => m.inputTokens != null)).toBe(false);
        await complete(api, w, 'A reply from another client', { threadId });
        await page.reload();
        await expect(mockAnswer(page)).toHaveCount(3);
        await meter.hover();
        await expect(count).toHaveCount(0);
    });

    test('compact keeps the transcript and starts the next call from the summary', async ({ page, api, workspace: w }) => {
        await openChat(page, w);
        await send(page, 'Use blue.', 1);
        await send(page, 'Remember that choice.', 2);
        await page.getByRole('button', { name: /Context usage/ }).click();
        const input = page.getByRole('textbox', { name: 'Message', exact: true });
        await expect(input).toHaveValue('');
        await input.fill('/com');
        const option = page.getByRole('option', { name: /compact/i });
        await expect(option).toBeVisible();
        await input.press('Escape');
        await expect(option).toHaveCount(0);
        await input.fill('/compact');
        const remove = page.getByRole('button', { name: 'Remove command' });
        await expect(remove).toHaveCount(0);
        await input.press('Tab');
        await expect(remove).toBeVisible();
        await remove.click();
        await expect(input).toHaveValue('');
        await input.fill('/');
        await option.click();
        await expect(remove).toBeVisible();
        await expect(page.getByText('Context compacted', { exact: true })).toHaveCount(0);
        await page.getByRole('button', { name: 'Send', exact: true }).click();
        await expect(page.getByText('Context compacted', { exact: true })).toBeVisible();
        await page.reload();
        await expect(page.getByRole('main').getByText('Use blue.', { exact: true })).toBeVisible();
        await expect(page.getByText('Context compacted', { exact: true })).toBeVisible();
        const threadId = page.url().split('#/chat/')[1];
        const next = await complete(api, w, 'What color?', { threadId });
        // Mock Gemini counts ten per message. Only the summary, new question and search call/result remain.
        expect(next.messages.at(-1).inputTokens).toBe(40);
    });

    test('copy a persisted assistant answer', async ({ page, api, workspace: w }) => {
        const answer = await complete(api, w, 'An answer to copy');
        await page.context().grantPermissions(['clipboard-read', 'clipboard-write']);
        await openChat(page, w, answer.threadId);
        await expect(mockAnswer(page)).toBeVisible();
        await page.getByRole('button', { name: 'Copy', exact: true }).click();
        await expect.poll(() => page.evaluate(() => navigator.clipboard.readText())).toContain('MOCK GEMINI RESPONSE');
    });

    test('attachment persists across follow-up, reload and download', async ({ page, api, workspace: w }) => {
        const answer = await complete(api, w, 'Start an attachment conversation');
        await openChat(page, w, answer.threadId);
        await expect(mockAnswer(page)).toBeVisible();
        const uploaded = apiResponse(page, 'POST', /\/documents\/upload-single$/);
        await page.locator('form').filter({ has: page.getByRole('textbox', { name: 'Message', exact: true }) }).locator('input[type=file]').setInputFiles(textFile);
        await expectOk(await uploaded);
        await expect(page.locator('form .gc-file:not(.loading)').filter({ hasText: 'least-squares' })).toBeVisible();
        await send(page, 'Read the attached text', 2);
        await page.reload();
        const attachment = page.getByRole('button', { name: /least-squares/ }).first();
        await expect(attachment).toBeVisible();
        const [download] = await Promise.all([page.waitForEvent('download'), attachment.click()]);
        expect(await download.failure()).toBeNull();
        expect(fs.readFileSync(await download.path())).toEqual(fs.readFileSync(textFile));
    });

    test('Sources opens the retrieved document', { tag: '@blocked', annotation: { type: 'blocked', description: 'Ephemeral source-metadata database dependency returns HTTP 500; backend/schema changes are out of scope.' } }, async ({ page, api, workspace: w }) => {
        await upload(api, w);
        await expectOk(await embeddings.getProjectEmbeddings(api, w.ownerToken, w.projectId));
        const answer = await complete(api, w, 'Find the least squares document');
        await openChat(page, w, answer.threadId);
        await expect(mockAnswer(page)).toBeVisible();
        const metadata = apiResponse(page, 'GET', /\/message-metadata\//);
        await page.getByRole('button', { name: /^(Sources|\d+ sources?)$/ }).click();
        await expectOk(await metadata);
        const source = page.getByRole('link').filter({ hasText: 'least-squares' }).first();
        const [documentPage] = await Promise.all([page.waitForEvent('popup'), source.click()]);
        await expect(documentPage.getByRole('heading', { name: 'least-squares', exact: true })).toBeVisible();
        await expect(documentPage.getByText(/least squares/i).first()).toBeVisible();
        await documentPage.close();
    });

    test('a new chat shows its sent image without downloading it again', async ({ page, workspace: w }) => {
        await openChat(page, w);
        const preview = '**/threads/*/documents/*/content';
        await page.route(preview, route => route.abort());
        const picker = page.locator('.gc-composer input[type=file]');
        const uploaded = apiResponse(page, 'POST', /\/documents\/upload-single$/);
        await picker.setInputFiles({ name: 'dot.png', mimeType: 'image/png', buffer: Buffer.from(PNG, 'base64') });
        await expectOk(await uploaded);
        await page.getByRole('button', { name: 'Send', exact: true }).click();
        await expect(mockAnswer(page)).toBeVisible();
        const image = page.getByRole('main').getByRole('img', { name: /dot/ });
        await expect(image).toHaveJSProperty('naturalWidth', 1);
    });

    test('an image beside another file keeps its preview after a reload and a follow-up', async ({ page, api, workspace: w }) => {
        const answer = await complete(api, w, 'Start a conversation with an image');
        await openChat(page, w, answer.threadId);
        await expect(mockAnswer(page)).toBeVisible();
        const picker = page.locator('form').filter({ has: page.getByRole('textbox', { name: 'Message', exact: true }) }).locator('input[type=file]');
        const input = page.getByRole('textbox', { name: 'Message', exact: true });
        await input.fill('Compare  please');
        await input.press('Home');
        await input.press('End');
        for (let i = 0; i < 7; i++) await input.press('ArrowLeft');
        for (const file of [textFile, { name: 'dot.png', mimeType: 'image/png', buffer: Buffer.from(PNG, 'base64') }]) {
            const uploaded = apiResponse(page, 'POST', /\/documents\/upload-single$/);
            await picker.setInputFiles(file);
            await expectOk(await uploaded);
        }
        const refs = input.locator('.gc-file-ref');
        await expect(refs).toHaveText([/least-squares/, 'image1']);
        await expect(refs.first()).toHaveAttribute('contenteditable', 'false');
        await expect(input).toHaveText(/Compare .*image1 please/);
        await expect(page.getByRole('button', { name: 'Send', exact: true })).toBeEnabled();
        await input.press('Enter');
        await expect(mockAnswer(page)).toHaveCount(2);
        await expect(page.locator('.bubble .gc-file-ref')).toHaveCount(2);
        const image = page.getByRole('main').getByRole('img', { name: /dot/ });
        await expect(image).toBeVisible();
        await page.reload();
        await expect(image).toBeVisible();
        await send(page, 'And one more question', 3);
        await expect(image).toBeVisible();
    });
});

test.describe('V2 find in chat on a phone', { tag: '@p1' }, () => {
    test.use({ viewport: { width: 375, height: 812 }, hasTouch: true, isMobile: true });

    test('a button opens it, and it fits the screen', async ({ page, api, workspace: w }) => {
        const answer = await complete(api, w, 'Something to find');
        await page.goto(`${inProject(w, 'agent-home')}#/chat/${answer.threadId}`);
        await expect(mockAnswer(page)).toBeVisible();
        await page.getByRole('button', { name: 'Find in chat' }).tap();
        const input = page.getByRole('textbox', { name: 'Find in chat' });
        await expect(input).toBeFocused();
        await input.fill('performance');
        const bar = page.getByRole('search', { name: 'Find in chat' });
        await expect(bar.getByText(/^1 \/ \d+$/)).toBeVisible();
        const box = await bar.boundingBox();
        expect(box.x).toBeGreaterThanOrEqual(10);
        expect(box.x + box.width).toBeLessThanOrEqual(365);
        // a smaller font makes iOS zoom the page when the field takes focus
        expect(await input.evaluate(el => parseFloat(getComputedStyle(el).fontSize))).toBeGreaterThanOrEqual(16);
        await bar.getByRole('button', { name: 'Close' }).tap();
        await expect(bar).toBeHidden();
    });
});

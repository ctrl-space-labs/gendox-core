const { test, expect } = require('../../../support/workspace');
const { sessionOf } = require('../../../support/login');
const { apiResponse, expectOk, inProject } = require('../../../support/app');
const { openChat, mockAnswer } = require('../../../support/v2/app');
const { complete, upload, createTask, messages } = require('../../../support/domain');

test.use({ storageState: sessionOf('testUser1') });

test('dropping a file routes it to chat or Knowledge by panel', async ({ page, workspace: w }) => {
    await openChat(page, w);
    const drop = async (target, name) => {
        const dataTransfer = await page.evaluateHandle(filename => {
            const transfer = new DataTransfer();
            transfer.items.add(new File(['Synthetic drop test'], filename, { type: 'text/plain' }));
            return transfer;
        }, name);
        await target.dispatchEvent('dragenter', { dataTransfer });
        await target.dispatchEvent('dragover', { dataTransfer });
        await target.dispatchEvent('drop', { dataTransfer });
        await dataTransfer.dispose();
    };

    const composer = page.getByRole('textbox', { name: 'Message', exact: true });
    const attachment = apiResponse(page, 'POST', /\/documents\/upload-single$/);
    await drop(composer, 'chat-drop.txt');
    await expectOk(await attachment);
    await expect(composer.locator('.gc-file-ref')).toHaveText('chat-drop.txt');
    await page.locator('.gc-files').getByTitle('Remove').click();
    await expect(composer.locator('.gc-file-ref')).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Deep thinking' })).toHaveCount(0);

    await page.getByTitle('Layout', { exact: true }).click();
    await page.getByRole('button', { name: 'Knowledge', exact: true }).click();
    const panel = page.getByPlaceholder('Find a document');
    await expect(panel).toBeVisible();
    const knowledgeUpload = apiResponse(page, 'POST', /\/documents\/upload$/);
    await drop(panel, 'knowledge-drop.txt');
    await expectOk(await knowledgeUpload);
    const dialog = page.getByRole('dialog');
    await expect(dialog.getByText('knowledge-drop.txt', { exact: true })).toBeVisible();
    await dialog.getByRole('button', { name: 'Close', exact: true }).last().click();
    await expect(page.getByText(/knowledge-drop/)).toBeVisible();
});

test('the mobile sidebar fills the screen while controls stay inside the safe area', async ({ page, workspace: w, browserName }) => {
    test.skip(browserName !== 'chromium', 'Safe area emulation uses the Chrome DevTools Protocol');
    await page.setViewportSize({ width: 375, height: 812 });
    const device = await page.context().newCDPSession(page);
    await device.send('Emulation.setSafeAreaInsetsOverride', { insets: { top: 54, bottom: 34 } });
    for (const route of ['agent-home', 'knowledge']) {
        await page.goto(inProject(w, route));
        const show = page.getByRole('button', { name: 'Show sidebar' });
        await expect(show).toBeVisible();
        expect((await show.boundingBox()).y).toBeGreaterThanOrEqual(54);
        await show.click();
        const drawer = page.locator('.sidebar');
        await expect(drawer).toBeVisible();
        expect(await drawer.boundingBox()).toMatchObject({ y: 0, height: 812 });
        expect((await drawer.locator('.side-toggle').boundingBox()).y).toBeGreaterThanOrEqual(54);
        const account = await drawer.locator('.account').boundingBox();
        expect(account.y + account.height).toBeLessThanOrEqual(812 - 34);
    }
});

test('menus stay anchored in both directions when the iPhone keyboard shifts the viewport', async ({ page, workspace: w }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await openChat(page, w);
    // Simulate WebKit reporting trigger rectangles relative to the visible area after the keyboard pans the page.
    await page.evaluate(() => {
        Object.defineProperties(visualViewport, { offsetTop: { value: 100 }, height: { value: 430 } });
        visualViewport.dispatchEvent(new Event('resize'));
    });
    for (const [title, opensUp] of [['New tab', false], ['More chat tools', true]]) {
        const button = page.getByTitle(title, { exact: true });
        await button.evaluate(el => {
            const rect = el.getBoundingClientRect();
            el.getBoundingClientRect = () => new DOMRect(rect.x, rect.y - visualViewport.offsetTop, rect.width, rect.height);
        });
        const trigger = await button.boundingBox();
        await button.click();
        await expect.poll(async () => {
            const menu = await page.locator('.pop').boundingBox();
            return Math.round(opensUp ? trigger.y - menu.y - menu.height : menu.y - trigger.y - trigger.height);
        }).toBe(6);
        await page.keyboard.press('Escape');
    }
});

test('Escape and Android Back dismiss the menu before the sidebar', async ({ page, workspace: w }) => {
    await page.setViewportSize({ width: 375, height: 812 });
    await openChat(page, w);
    const back = () => page.evaluate(() => !window.dispatchEvent(new Event('gendox:back', { cancelable: true })));
    const account = page.locator('.sidebar .account');
    for (const dismiss of [() => page.keyboard.press('Escape'), back]) {
        await page.getByRole('button', { name: 'Show sidebar' }).click();
        await account.click();
        await expect(page.locator('.pop')).toBeVisible();
        await dismiss();
        await expect(page.locator('.pop')).toBeHidden();
        await expect(account).toBeVisible();
        await dismiss();
        await expect(account).toBeHidden();
    }
    expect(await back()).toBe(false);
});

test('a failed chat list can be retried without reloading the workspace', async ({ page, api, workspace: w }) => {
    const { threadId } = await complete(api, w, 'Retry the list');
    await page.route('**/threads?**', route => route.fulfill({ status: 503 }), { times: 1 });
    await openChat(page, w);
    const alert = page.locator('.sidebar').getByRole('alert');
    await alert.getByRole('button', { name: 'Try again' }).click();
    await expect(page.locator(`.recents a[href$="#/chat/${threadId}"]`)).toBeVisible();
    await expect(alert).toBeHidden();
});

test('the sidebar marks the focused chat; New chat opens one tab per click', async ({ page, api, workspace: w }) => {
    const first = await complete(api, w, 'First saved conversation');
    const second = await complete(api, w, 'Second saved conversation');
    const recent = id => page.locator(`.recents a[href$="#/chat/${id}"]`);
    const selected = page.locator('.recents a[aria-current="page"]');

    await openChat(page, w, first.threadId);
    await expect(recent(first.threadId)).toHaveAttribute('aria-current', 'page');
    await recent(second.threadId).click();
    await expect(recent(second.threadId)).toHaveAttribute('aria-current', 'page');
    await expect(selected).toHaveCount(1);

    // a slow CPU: the page handles #/chat/new twice, and on a fast one both new chats get the same id and merge
    const cdp = await page.context().newCDPSession(page);
    await cdp.send('Emulation.setCPUThrottlingRate', { rate: 6 });
    const tabs = page.locator('.tab');
    const before = await tabs.count();
    for (let i = 1; i <= 2; i++) {
        await page.getByRole('link', { name: 'New chat', exact: true }).click();
        await expect(tabs).toHaveCount(before + i);
        await expect(selected).toHaveCount(0);
    }

    const navigation = page.getByRole('navigation', { name: 'Agent' });
    for (const name of ['Tasks', 'Knowledge', 'Artifacts', 'Agent settings']) {
        await expect(navigation.getByRole('link', { name, exact: true })).toBeVisible();
    }
    await expect(navigation.getByRole('link', { name: 'Agent settings' })).toHaveAttribute('href', /agent-behavior/);
    await page.getByRole('navigation').getByRole('link', { name: 'Tasks', exact: true }).click();
    await expect(selected).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Settled', exact: true })).toBeVisible();
    await expect(page.getByPlaceholder('Search chats')).toBeVisible();
    await page.getByRole('link', { name: 'New chat', exact: true }).click();
    await expect(page).toHaveURL(/agent-home.*#\/chat\/new/);
});

test('a mentioned task and document are sent as links with their ids', async ({ page, api, workspace: w }) => {
    const document = await upload(api, w);
    const task = await createTask(api, w, 'DOCUMENT_INSIGHTS', 'T12 b');
    await openChat(page, w);
    const input = page.getByRole('textbox', { name: 'Message', exact: true });

    await input.fill('Read the results of @T12 b');
    await expect(page.getByRole('option', { name: 'T12 b' })).toBeVisible();
    await input.press('Enter');
    await expect(input).toHaveValue('Read the results of @T12 b ');
    await expect(page.getByRole('listbox')).toHaveCount(0);

    await input.pressSequentially('and @least');
    await page.getByRole('option', { name: /least-squares/ }).click();
    await expect(input).toHaveValue(/^Read the results of @T12 b and @least-squares\S* $/);

    const response = apiResponse(page, 'POST', /\/messages\/completions$/);
    await input.press('Enter');
    const sent = await response;
    await expectOk(sent);
    const value = sent.request().postDataJSON().value;
    expect(value).toContain(`[@T12 b](/gendox/tasks/document-insights?taskId=${task.id})`);
    expect(value).toContain(`(/gendox/document-instance?documentId=${document.id})`);
    await expect(mockAnswer(page)).toBeVisible();

    await expect(page).toHaveURL(/#\/chat\/[a-f0-9-]{36}$/i);
    const threadId = page.url().split('#/chat/')[1];
    expect((await messages(api, w, threadId)).find(m => m.role === 'user').value).toBe(value);
    await page.reload();
    await expect(page.locator('main').getByRole('link', { name: '@T12 b', exact: true })).toBeVisible();
});

test('the mention picker ignores email addresses and closes with Escape', async ({ page, workspace: w }) => {
    await openChat(page, w);
    const input = page.getByRole('textbox', { name: 'Message', exact: true });

    await input.fill('Email person@example.com');
    await expect(page.getByRole('listbox')).toHaveCount(0);
    await input.fill('@no-such-document-or-task');
    await expect(page.getByRole('status')).toHaveText('No matching tasks or documents.');
    await input.press('Escape');
    await expect(page.getByRole('listbox')).toHaveCount(0);

    await input.fill('');
    await page.getByRole('button', { name: 'Mention a task or document (@)', exact: true }).click();
    await expect(input).toHaveValue('@');
    await expect(page.getByRole('listbox')).toBeVisible();
});

test('active and pinned order survives reload, settle and reopen', async ({ page, api, workspace: w }) => {
    const ids = [];
    for (const title of ['Oldest', 'Middle', 'Newest']) {
        const { threadId } = await complete(api, w, title);
        ids.unshift(threadId);
    }
    await openChat(page, w);
    const links = page.locator('.recent-chat a');
    const row = id => page.locator('.recent-chat').filter({ has: page.locator(`a[href$="#/chat/${id}"]`) });
    const check = async order => {
        await expect(links).toHaveCount(order.length);
        for (const [index, id] of order.entries()) {
            await expect(links.nth(index)).toHaveAttribute('href', new RegExp(id + '$'));
        }
    };
    const choose = async (id, name) => {
        await row(id).getByTitle('Conversation options').click();
        const response = apiResponse(page, 'PUT', /\/preference$/);
        await page.getByRole('button', { name, exact: true }).click();
        await expectOk(await response);
    };
    const [a, b, c] = ids;
    await check(ids);
    // Drop beyond the rows, where a user naturally releases at either end.
    const top = page.getByRole('button', { name: 'Unsettled', exact: true });
    const pane = page.locator('.open-chats');
    await row(c).dragTo(top);
    await check([c, a, b]);
    await page.reload();
    await check([c, a, b]);
    await row(c).dragTo(pane, { targetPosition: { x: 60, y: (await pane.boundingBox()).height - 10 } });
    await check(ids);
    await page.reload();
    await check(ids);
    await choose(c, 'Move up');
    await check([a, c, b]);
    await page.reload();
    await check([a, c, b]);
    await choose(b, 'Pin');
    await choose(a, 'Pin');
    await check([a, b, c]);
    const response = apiResponse(page, 'PUT', /\/preference$/);
    await row(b).dragTo(row(a), { targetPosition: { x: 15, y: 3 } });
    await expectOk(await response);
    await page.reload();
    await check([b, a, c]);
    const currentUrl = page.url();
    const settle = row(c).getByRole('button', { name: 'Settle conversation' });
    await row(c).hover();
    await expect(settle).toBeVisible({ timeout: 2000 });
    await settle.hover();
    await settle.click();
    await check([b, a]);
    await expect(page).toHaveURL(currentUrl);
    await page.reload();
    await check([b, a]);
    const section = name => page.getByRole('button', { name, exact: true });
    for (const name of ['Pinned', 'Unsettled', 'Settled']) {
        await expect(section(name)).toHaveCSS('border-top-width', '0px');
        await expect(section(name)).toHaveCSS('appearance', 'none');
    }
    await expect(section('Settled')).toHaveAttribute('aria-expanded', 'false');
    const search = page.getByPlaceholder('Search chats');
    await search.fill('MOCK GEMINI');
    await check([b, a, c]);
    await search.clear();
    await check([b, a]);
    await section('Pinned').click();
    await check([]);
    await section('Pinned').click();
    await section('Settled').click();
    await check([b, a, c]);
    await expect(settle).toHaveCount(0);
    await choose(c, 'Reopen');
    await choose(c, 'Settle');
    await expect(row(c).getByRole('button', { name: 'Settle conversation' })).toHaveCount(0);
    await choose(c, 'Reopen');
    await section('Settled').click();
    await page.reload();
    await check([b, a, c]);
    await section('Unsettled').click();
    await check([b, a]);
});

test('two chats keep independent drafts while hiding, restoring and resizing the dock', async ({ page, workspace: w }) => {
    await openChat(page, w);
    const layout = page.getByTitle('Layout', { exact: true });
    const inputs = page.locator('.gc-window:visible').getByRole('textbox', { name: 'Message' });
    await inputs.first().fill('Main draft');
    await layout.click();
    await page.locator('.dock-chooser').getByRole('button', { name: 'New chat' }).click();
    await inputs.nth(1).fill('Side draft');
    const headers = page.locator('.group-h');
    expect((await headers.first().boundingBox()).y).toBe((await headers.last().boundingBox()).y);
    await layout.click();
    await expect(inputs).toHaveCount(1);
    await expect(inputs.first()).toHaveValue('Main draft');
    await layout.click();
    await expect(inputs.nth(1)).toHaveValue('Side draft');
    await page.setViewportSize({ width: 375, height: 812 });
    await expect(inputs).toHaveCount(1);
    await expect(page.getByTitle('Other tabs')).toBeVisible();
    await page.getByTitle('Other tabs').click();
    await page.locator('.pop').getByRole('button', { name: 'New chat' }).click();
    await expect(inputs.first()).toHaveValue('Side draft');
    await page.setViewportSize({ width: 1280, height: 800 });
    await expect(inputs.nth(1)).toHaveValue('Side draft');
});

for (const variant of ['widget', 'panel']) {
    test(`embedded ${variant} keeps its own controls and sends a message in an iframe`, async ({ page, workspace: w }) => {
        const { frontendURL } = require('../../../tests.config');
        const host = `${frontendURL}/e2e-embed-host/`;
        await page.route(host, route => route.fulfill({ contentType: 'text/html', body:
            `<!doctype html><title>Embed</title><body><script id="gendox-chat-script"
             src="${frontendURL}/gendox-sdk/gendox-widget-plugin.js" data-gendox-src="${frontendURL}"
             data-organization-id="${w.organizationId}" data-project-id="${w.projectId}"
             data-gendox-variant="${variant}" data-gendox-chat-initial-state="open"></script></body>` }));
        await page.goto(host);
        const chat = page.frameLocator('#gendox-chat-iframe-id');
        const input = chat.getByRole('textbox', { name: 'Message', exact: true });
        await expect(input).toBeVisible();
        await expect(chat.locator('.group-h, .home-picker, .sidebar')).toHaveCount(0);
        await expect(chat.locator('.gc-head')).toHaveCount(variant === 'widget' ? 1 : 0);
        if (variant === 'widget') {
            await chat.getByTitle('Your conversations').click();
            await chat.getByPlaceholder('Search chats').fill('does not exist');
            await expect(chat.getByText('No matching chats')).toBeVisible();
            await chat.locator('.gc-drawer').getByTitle('Close').click();
        }
        await input.fill('Hello from the embedded chat');
        await chat.getByRole('button', { name: 'Send', exact: true }).click();
        await expect(chat.getByText('MOCK GEMINI RESPONSE FOR PERFORMANCE TESTING', { exact: true })).toBeVisible();
    });
}

test('open a saved chat on the right and drag its tab back without losing a draft', async ({ page, api, workspace: w }) => {
    const thread = await complete(api, w, 'Start on the side');
    await openChat(page, w);
    const search = page.getByPlaceholder('Search chats');
    await search.fill('no matching conversation');
    await expect(page.getByText('No matching chats')).toBeVisible();
    await search.clear();
    const row = page.locator('.recent-chat').filter({ has: page.locator(`a[href$="#/chat/${thread.threadId}"]`) });
    await row.getByTitle('Conversation options').click();
    await page.getByRole('button', { name: 'Open on the right' }).click();
    const panes = page.locator('.dock .group');
    await expect(panes).toHaveCount(2);
    const input = panes.last().getByRole('textbox', { name: 'Message', exact: true });
    await input.fill('Keep this draft');
    await panes.last().locator('.tab.on').dragTo(panes.first().locator('.group-b'));
    await expect(panes).toHaveCount(1);
    await expect(page.locator('.gc-window:visible textarea')).toHaveValue('Keep this draft');
    await row.getByTitle('Conversation options').click();
    await page.getByRole('button', { name: 'Open on the right' }).click();
    await expect(panes).toHaveCount(2);
    await expect(input).toHaveValue('Keep this draft');
});

test('the mobile drawer starts a fresh chat even at the new-chat URL', async ({ page, workspace: w }) => {
    await page.setViewportSize({ width: 375, height: 812 });
    await page.goto(`${inProject(w, 'agent-home')}#/chat/new`);
    const input = page.getByRole('textbox', { name: 'Message', exact: true });
    await input.fill('Keep this draft');
    await page.getByRole('button', { name: 'Show sidebar' }).click();
    await page.getByRole('link', { name: 'New chat', exact: true }).click();
    await expect(input).toHaveValue('');
    await expect(page.locator('.sidebar')).not.toBeInViewport();
    await page.getByTitle('Other tabs').click();
    await page.locator('.pop').getByRole('button', { name: 'New chat' }).click();
    await expect(input).toHaveValue('Keep this draft');
});

test('the right pane chooser moves an already open tab instead of duplicating it', async ({ page, workspace: w }) => {
    await openChat(page, w);
    await page.getByTitle('New tab', { exact: true }).click();
    await page.locator('.pop').getByRole('button', { name: 'Knowledge', exact: true }).click();
    await page.getByTitle('Layout', { exact: true }).click();
    await page.locator('.dock-chooser').getByRole('button', { name: 'Knowledge', exact: true }).click();
    const panes = page.locator('.dock .group');
    await expect(panes).toHaveCount(2);
    await expect(panes.first().getByRole('textbox', { name: 'Message' })).toBeVisible();
    await expect(panes.last().getByPlaceholder('Find a document')).toBeVisible();
    await expect(page.locator('.tab')).toHaveCount(2);
});

for (const side of [false, true]) {
    test(`quote a passage in ${side ? 'a side chat' : 'this chat'} and edit it without changing the draft`, async ({ page, api, workspace: w }) => {
        const thread = await complete(api, w, 'Source conversation');
        await openChat(page, w, thread.threadId);
        await expect(mockAnswer(page)).toBeVisible();
        const source = page.locator('.gc-window:visible').first();
        const draft = source.getByRole('textbox', { name: 'Message', exact: true });
        await draft.fill('Original draft');
        await draft.press('End');
        for (let i = 0; i < 5; i++) await draft.press('ArrowLeft');
        const passage = 'MOCK GEMINI RESPONSE FOR PERFORMANCE TESTING';
        const answer = mockAnswer(page);
        await answer.scrollIntoViewIfNeeded();
        const top = (await answer.boundingBox()).y;
        await answer.evaluate(node => window.getSelection().selectAllChildren(node));
        await expect(page.getByRole('button', { name: 'Quote', exact: true })).toBeVisible();
        expect((await answer.boundingBox()).y).toBeCloseTo(top, 0);
        const toolbar = await page.getByRole('button', { name: 'Quote', exact: true }).boundingBox();
        expect(Math.abs(toolbar.y - top)).toBeLessThan(80);
        await page.getByRole('button', { name: side ? 'Ask in side chat' : 'Quote', exact: true }).click();
        const target = page.locator('.gc-window:visible').last();
        const input = target.getByRole('textbox', { name: 'Message', exact: true });
        const preview = target.locator('.gc-composer .gc-quote');
        await expect(preview).toContainText(passage);
        if (side) await expect(draft).toHaveValue('Original draft');
        else await expect(input).toHaveText('Original ' + passage + 'draft');
        await expect(page.locator('.dock .group')).toHaveCount(side ? 2 : 1);
        await page.keyboard.type(' here ');
        await expect(input).toHaveText((side ? '' : 'Original ') + passage + ' here ' + (side ? '' : 'draft'));
        await preview.getByTitle('Edit quote').click();
        const editor = page.getByRole('dialog');
        const edited = side ? 'Edited passage '.repeat(60) : 'Edited passage\nSecond line';
        await editor.getByRole('textbox').fill(edited);
        await editor.getByRole('button', { name: 'Save', exact: true }).click();
        await page.reload();
        await expect(preview).toContainText('Edited passage');
        await expect(input).toContainText('here');
        if (side) {
            const remove = preview.getByTitle('Remove quote');
            await expect(remove).toBeInViewport({ ratio: 1 });
            await remove.click();
            await expect(preview).toHaveCount(0);
            await expect(input).toHaveValue(' here ');
            await expect(draft).toHaveValue('Original draft');
        } else {
            await expect(target.getByRole('button', { name: 'Send', exact: true })).toBeEnabled();
            await input.press('Enter');
            await expect(preview).toHaveCount(0);
            await expect(target.locator('.bubble .gc-quote')).toContainText('Second line');
            await expect(target.locator('.gc-turn')).toHaveCount(2);
            await target.getByTitle('More chat tools').click();
            await page.getByRole('button', { name: 'Jump to a message', exact: true }).click();
            await expect(page.getByRole('dialog')).toContainText('Source conversation');
            await expect(page.locator('.gc-message-link').first()).toHaveCSS('appearance', 'none');
            await expect.poll(async () => (await messages(api, w, thread.threadId)).some(
                m => m.value === 'Original <q>Edited passage\nSecond line</q> here draft'
            )).toBe(true);
        }
    });
}

for (const mobile of [false, true]) {
    test(`jump to an earlier turn from the ${mobile ? 'mobile menu' : 'message picker'}`, async ({ page, api, workspace: w }) => {
        const { threadId } = await complete(api, w, 'First question');
        await complete(api, w, 'Second question', { threadId });
        await complete(api, w, 'Last question', { threadId });
        await openChat(page, w, threadId);
        await page.setViewportSize({ width: mobile ? 390 : 1024, height: 550 });
        const turns = page.locator('.gc-turn');
        await expect(turns).toHaveCount(3);
        await expect(turns.first()).not.toBeInViewport();
        const picker = page.getByRole('navigation', { name: 'Conversation messages' });
        if (mobile) {
            await expect(picker.getByRole('button')).toHaveCount(0);
            await page.getByRole('button', { name: 'More chat tools' }).click();
            await page.getByRole('button', { name: 'Jump to a message' }).click();
            await page.getByRole('dialog').getByRole('button', { name: /First question/ }).click();
        } else {
            const markers = picker.getByRole('button');
            await expect(markers).toHaveCount(3);
            await expect(markers.last()).toHaveAttribute('aria-current', 'true');
            await markers.first().hover();
            await expect(picker).toContainText('First question');
            await expect(picker).toContainText('MOCK GEMINI RESPONSE');
            await markers.first().click();
            await expect(markers.first()).toHaveAttribute('aria-current', 'true');
        }
        await expect(turns.first()).toBeInViewport();
        // Growing the latest reply must not pull the reader back to the bottom.
        await turns.last().evaluate(turn => { turn.style.minHeight = '3000px'; });
        await expect(turns.last()).not.toBeInViewport();
        await expect(turns.first()).toBeInViewport();
        if (!mobile) {
            await page.keyboard.press('ArrowDown');
            await expect(picker).toContainText('Second question');
            await page.keyboard.press('Enter');
            await expect(turns.nth(1)).toBeInViewport();
            await expect(turns.first()).not.toBeInViewport();
            await page.getByTitle('Layout', { exact: true }).click();
            await page.locator('.dock-chooser').getByRole('button', { name: 'Knowledge', exact: true }).click();
            await expect(picker.getByRole('button')).toHaveCount(0);
        }
    });
}

test('the message picker follows a long chat and previews offscreen turns by keyboard', async ({ page, api, workspace: w }) => {
    const { threadId } = await complete(api, w, 'Long conversation');
    const content = Array.from({ length: 80 }, (_, i) => ({
        id: crypto.randomUUID(),
        createdAt: new Date(1700000000000 + i * 1000).toISOString(),
        role: i % 2 ? 'assistant' : 'user',
        value: i % 2 ? 'A short answer.' : 'Question ' + (i / 2 + 1)
    }));
    await page.route(`**/threads/${threadId}/messages?**`, route => route.fulfill({ json: { content } }));
    await page.setViewportSize({ width: 1280, height: 720 });
    await openChat(page, w, threadId);
    const picker = page.getByRole('navigation', { name: 'Conversation messages' });
    const markers = picker.getByRole('button');
    await expect(markers).toHaveCount(40);
    await expect(markers.last()).toBeInViewport();
    await expect(markers.first()).toBeInViewport();
    await page.setViewportSize({ width: 1280, height: 500 });
    await markers.last().press('Home');
    await expect(markers.first()).toBeFocused();
    await expect(picker).toContainText('Question 1');
    await page.keyboard.press('Enter');
    await expect(page.locator('.gc-turn').first()).toBeInViewport();
    await page.keyboard.press('End');
    await expect(picker).toContainText('Question 40');
    await page.keyboard.press('Escape');
    await expect(picker).toHaveText('');
    await page.locator('.gc-turn').nth(15).evaluate(turn => turn.scrollIntoView({ block: 'start' }));
    await expect(markers.nth(15)).toHaveAttribute('aria-current', 'true');
});

test('workflows live in the composer menu and insert without sending', async ({ page, workspace: w }) => {
    await openChat(page, w);
    const input = page.getByRole('textbox', { name: 'Message', exact: true });
    const tools = page.getByTitle('More chat tools');
    const templates = page.getByRole('button', { name: 'Workflows', exact: true });
    await expect(templates).toHaveCount(0);
    await input.fill('Summarize in a table');
    await tools.click();
    await expect(page.getByRole('button', { name: 'Jump to a message', exact: true })).toHaveCount(0);
    await templates.click();
    await page.getByRole('button', { name: 'Save as workflow' }).click();
    const dialog = page.getByRole('dialog');
    for (const name of ['Insert', 'Copy']) {
        const action = dialog.getByRole('button', { name, exact: true });
        await expect(action).toBeVisible();
        expect((await action.boundingBox()).height).toBeGreaterThanOrEqual(34);
    }
    await page.keyboard.press('Escape');
    await input.fill('New prompt');
    await tools.click();
    await templates.click();
    await page.getByRole('button', { name: 'Insert', exact: true }).click();
    await expect(input).toHaveValue('New prompt\n\nSummarize in a table');
    await expect(page.locator('.gc-turn')).toHaveCount(0);
});

test('a task mention can follow an inline quote', async ({ page, api, workspace: w }) => {
    const task = await createTask(api, w, 'DOCUMENT_INSIGHTS', 'T12 b');
    const thread = await complete(api, w, 'Quote source');
    await openChat(page, w, thread.threadId);
    const answer = mockAnswer(page);
    await answer.scrollIntoViewIfNeeded();
    const input = page.getByRole('textbox', { name: 'Message', exact: true });
    await input.fill('Compare ');
    await answer.evaluate(node => window.getSelection().selectAllChildren(node));
    await page.getByRole('button', { name: 'Quote', exact: true }).click();
    await expect(input.locator('.gc-quote')).toHaveCount(1);
    await input.pressSequentially(' with @T1');
    await expect(page.getByRole('listbox')).toBeVisible();
    await input.press('Escape');
    await expect(page.getByRole('listbox')).toBeHidden();
    await input.pressSequentially('2');
    await page.getByRole('option', { name: 'T12 b' }).click();
    await expect(input).toContainText('with @T12 b');
    const response = apiResponse(page, 'POST', /\/messages\/completions$/);
    await input.press('Enter');
    const value = (await response).request().postDataJSON().value;
    expect(value.trim()).toBe(`Compare <q>MOCK GEMINI RESPONSE FOR PERFORMANCE TESTING</q> with [@T12 b](/gendox/tasks/document-insights?taskId=${task.id})`);
});

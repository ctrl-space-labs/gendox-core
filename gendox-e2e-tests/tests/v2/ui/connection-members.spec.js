const { test, expect } = require('../../../support/workspace');
const { sessionOf } = require('../../../support/login');
const { inProject } = require('../../../support/app');

test.use({ storageState: sessionOf('testUser1') });

for (const [screen, button] of [['agent-members', 'Invite by email'], ['organization-members', 'Invite people']]) {
    test(`V2 ${screen} confirms effective connection access before sending`, async ({ page, workspace: w }) => {
        let sent = 0;
        await page.route('**/organization-plans', route => route.fulfill({
            json: { subscriptionPlan: { sku: 'test-with-invitations' } }
        }));
        await page.route('**/connections/member-access', route => route.fulfill({
            json: { services: ['work (GMAIL)', 'files (DRIVE)'], revision: 'reviewed' }
        }));
        // Capture every invitation locally. No email leaves the test.
        await page.route('**/invitations*', route => {
            if (route.request().method() !== 'POST') return route.continue();
            sent++;
            expect(new URL(route.request().url()).searchParams.get('connectionReview')).toBe('reviewed');
            return route.fulfill({ json: {} });
        });
        await page.goto(inProject(w, screen));
        await page.getByRole('button', { name: button, exact: true }).click();
        const dialog = page.getByRole('dialog');
        const email = dialog.getByRole('textbox').first();
        await email.fill('person@example.invalid');
        await expect(dialog.getByText(/work .*GMAIL.*files .*DRIVE/)).toBeVisible();
        const send = dialog.getByRole('button', { name: /Send invitation/ });
        await expect(send).toBeDisabled();
        await email.press('Enter');
        expect(sent).toBe(0);
        const confirm = dialog.getByRole('checkbox', { name: /I want to share/ });
        await confirm.check();
        await expect(send).toBeEnabled();
        await email.fill('changed@example.invalid');
        await expect(send).toBeDisabled();
        await confirm.check();
        await send.click();
        await expect(dialog).toHaveCount(0);
        expect(sent).toBe(1);
    });
}

test('V2 adding existing members fails closed if checking access fails', async ({ page, workspace: w }) => {
    await page.route('**/connections/member-access', route => route.fulfill({ status: 503, json: {} }));
    await page.goto(inProject(w, 'agent-members'));
    await page.getByRole('button', { name: 'Add from organization' }).click();
    const dialog = page.getByRole('dialog');
    await expect(dialog.getByRole('alert')).toContainText('Couldn’t check connected services');
    await expect(dialog.getByRole('button', { name: 'Add', exact: true })).toBeDisabled();
});

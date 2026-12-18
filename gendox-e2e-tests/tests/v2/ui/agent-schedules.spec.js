const { test, expect } = require('../../../support/workspace');
const { sessionOf } = require('../../../support/login');
const { inProject } = require('../../../support/app');

test.use({ storageState: sessionOf('testUser1') });

test('a weekday briefing runs, opens a chat, pauses, resumes and retires', async ({ page, workspace: w }) => {
    test.setTimeout(90000);
    await page.goto(inProject(w, 'agent-tools'));
    await page.getByRole('link', { name: 'Schedules', exact: true }).click();
    await page.getByRole('button', { name: 'New schedule' }).click();
    const dialog = page.getByRole('dialog');
    await dialog.getByRole('button', { name: 'Use morning briefing' }).click();
    await expect(dialog.getByLabel('Time (UTC)')).toHaveValue('06:00');
    await dialog.getByRole('button', { name: 'Create schedule' }).click();
    await expect(page.getByText('Weekdays at 06:00 UTC', { exact: false })).toBeVisible();
    await page.reload();
    await page.getByRole('button', { name: 'Run now' }).click();
    await expect(dialog.getByText('Completed', { exact: true })).toBeVisible({ timeout: 35000 });
    const chat = dialog.getByRole('link', { name: 'Open chat' });
    await expect(chat).toHaveAttribute('href', /#\/chat\/[a-f0-9-]+$/);
    await chat.click();
    await expect(page).toHaveURL(/#\/chat\/[a-f0-9-]+$/);
    await expect(page.getByText(/What do I need to know for today/).first()).toBeVisible();
    await page.setViewportSize({ width: 390, height: 840 });
    await page.goto(inProject(w, 'agent-schedules'));
    await page.getByRole('button', { name: 'Pause', exact: true }).click();
    await expect(page.getByRole('button', { name: 'Run now' })).toBeDisabled();
    await page.getByRole('button', { name: 'Resume', exact: true }).click();
    await expect(page.getByRole('button', { name: 'Run now' })).toBeEnabled();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
    await page.getByRole('button', { name: 'Remove Morning briefing' }).click();
    await dialog.getByRole('button', { name: 'Remove', exact: true }).click();
    await expect(page.getByText('No schedules yet')).toBeVisible();
});

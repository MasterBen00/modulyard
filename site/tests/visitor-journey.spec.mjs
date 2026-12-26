import { expect, test } from '@playwright/test';

test('a visitor can pick, try, customize, and share Wholesale', async ({ page, browser, baseURL }) => {
  const errors = [];
  page.on('pageerror', (error) => errors.push(error.message));

  await page.goto('/');
  await page.getByRole('link', { name: 'Find my starter kit' }).click();
  await page.getByRole('radio', { name: /Buy, sell, or make products/ }).check();
  await page.getByRole('button', { name: 'Continue' }).click();
  await page.getByRole('radio', { name: 'We supply other businesses' }).check();
  await page.getByRole('button', { name: 'Continue' }).click();
  await page.getByRole('radio', { name: 'Quote, ship, and invoice customer orders' }).check();
  await page.getByRole('button', { name: 'See my kit' }).click();

  const recommendation = page.getByRole('region', { name: 'Wholesale', exact: true });
  await expect(recommendation.getByText(/Sales, Inventory, and Accounting/)).toBeVisible();
  await recommendation.getByRole('link', { name: 'Watch the Wholesale walkthrough' }).click();
  await expect(page).toHaveURL(/\/demo\/#order-to-payment$/);

  const walkthrough = page.getByRole('region', { name: 'Wholesale walkthrough' });
  await walkthrough.getByRole('link', { name: 'Payment', exact: true }).click();
  const payment = walkthrough.getByRole('article', { name: 'Confirm the invoice is paid' });
  await expect(payment).toBeVisible();
  const screenshot = payment.getByRole('img', { name: /Settled invoice/ });
  await screenshot.scrollIntoViewIfNeeded();
  await expect.poll(() => screenshot.evaluate((image) => image.naturalWidth)).toBeGreaterThan(0);

  await payment.getByRole('link', { name: 'Use this kit' }).click();
  await expect(page).toHaveURL(/\/how-it-works\/\?kit=wholesale#generate$/);
  await page.getByRole('link', { name: 'See what this kit includes' }).click();
  await page.getByRole('link', { name: /Customize this kit/ }).click();
  await expect(page).toHaveURL(/\/kits\/build\/\?kit=wholesale$/);

  await page.getByLabel('App name').fill('Northwind Supply');
  const extraModule = page.getByRole('checkbox', { name: 'Delivery', exact: true });
  await extraModule.check();
  const command = 'node cli/modulyard.mjs new ../northwind-supply --name "Northwind Supply" --kit wholesale --modules delivery';
  await expect(page.locator('[data-builder-command] code')).toHaveText(command);

  await page.context().grantPermissions(['clipboard-read', 'clipboard-write']);
  await page.getByText('Save, print, or share', { exact: true }).click();
  await page.getByRole('button', { name: 'Copy configuration link' }).click();
  await expect(page.getByText('Configuration link copied.')).toBeVisible();
  const sharedUrl = new URL(await page.evaluate(() => navigator.clipboard.readText()));
  expect(sharedUrl.origin).toBe(new URL(baseURL).origin);

  const fresh = await browser.newContext();
  try {
    const shared = await fresh.newPage();
    shared.on('pageerror', (error) => errors.push(error.message));
    await shared.goto(sharedUrl.href);
    await expect(shared.getByLabel('Starting kit')).toHaveValue('wholesale');
    await expect(shared.getByLabel('App name')).toHaveValue('Northwind Supply');
    await expect(shared.getByRole('checkbox', { name: 'Delivery', exact: true })).toBeChecked();
    await expect(shared.locator('[data-builder-command] code')).toHaveText(command);
    await shared.emulateMedia({ media: 'print' });
    const plan = shared.getByRole('article', { name: 'Northwind Supply' });
    await expect(plan.locator('[data-plan-command]')).toHaveText(command);
    await expect(plan.getByRole('link', { name: 'Wholesale first-run checklist' })).toHaveAttribute('href', '/how-it-works/?kit=wholesale#wholesale-first-run');
    await expect(plan.getByRole('link', { name: 'Watch the Wholesale walkthrough' })).toHaveAttribute('href', '/demo/#order-to-payment');
  } finally {
    await fresh.close();
  }
  expect(errors).toEqual([]);
});

test('the print view shows the current plan and explains automatic modules', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.addInitScript(() => { window.print = () => { window.printRequested = true; }; });
  await page.goto('/kits/build/?kit=');
  await page.getByText('Save, print, or share', { exact: true }).click();
  const print = page.getByRole('button', { name: 'Print or save setup plan' });
  await expect(print).toBeDisabled();
  await page.getByLabel('App name').fill('Warehouse Desk');
  await page.getByRole('checkbox', { name: 'Inventory', exact: true }).check();
  await expect(print).toBeEnabled();
  await page.getByLabel('App name').fill('!');
  await expect(print).toBeDisabled();
  await page.getByLabel('App name').fill('Warehouse Desk');
  await expect(page.locator('[data-setup-plan]')).toBeHidden();
  await print.click();
  expect(await page.evaluate(() => window.printRequested)).toBe(true);

  await page.emulateMedia({ media: 'print' });
  const plan = page.getByRole('article', { name: 'Warehouse Desk' });
  await expect(plan).toBeVisible();
  await expect(plan.getByText('Start from scratch')).toBeVisible();
  await expect(plan.getByText('Inventory', { exact: true })).toBeVisible();
  await expect(plan.getByText('Accounting — required by Inventory')).toBeVisible();
  await expect(plan.locator('[data-plan-command]')).toHaveText('node cli/modulyard.mjs new ../warehouse-desk --name "Warehouse Desk" --modules inventory');
  await expect(plan.getByRole('link', { name: 'Starter guide' })).toHaveAttribute('href', '/how-it-works/#before-you-start');
  await expect(page.getByRole('button', { name: 'Copy configuration link' })).toBeHidden();
  await expect(page.getByRole('banner')).toBeHidden();
});

test('the starter guide keeps every kit name in its chooser', async ({ page }) => {
  await page.goto('/how-it-works/?kit=agency');
  const chooser = page.getByLabel('Starter kit', { exact: true });
  const names = await chooser.locator('option').allTextContents();
  await expect(chooser.locator('option:checked')).toHaveText('Agency');
  await chooser.selectOption('wholesale');
  expect(await chooser.locator('option').allTextContents()).toEqual(names);
  await expect(page.locator('p[data-first-task]')).toContainText('Sales orders');
});

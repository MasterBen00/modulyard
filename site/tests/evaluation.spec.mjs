import { readFile } from 'node:fs/promises';
import AxeBuilder from '@axe-core/playwright';
import { expect, test } from '@playwright/test';

test('Agency hours become a draft only after approval', async ({ page }) => {
  await page.goto('/demo/agency-sandbox/');
  const hours = page.getByRole('spinbutton', { name: 'Billable hours' });
  await hours.fill('25');
  await page.getByRole('button', { name: 'Submit time for approval' }).click();
  await expect(page.getByRole('heading', { name: 'Log billable time' })).toBeVisible();
  await hours.fill('6.25');
  await page.getByRole('button', { name: 'Submit time for approval' }).click();
  await expect(page.getByRole('status')).toHaveText('Submitted 6.25 hours for review.');
  await expect(page.getByRole('heading', { name: 'Approve the time entry' })).toBeFocused();
  await page.getByRole('button', { name: 'Approve time', exact: true }).press('Enter');
  await page.getByRole('button', { name: 'Create draft invoice' }).click();
  await expect(page.locator('[data-agency-invoice]')).toHaveText('Draft');
  await expect(page.locator('[data-agency-total]')).toHaveText('$406.25');
  await page.getByRole('link', { name: 'Use the Agency kit' }).click();
  await expect(page.getByRole('heading', { name: 'Agency setup path' })).toBeVisible();
  await expect(page.getByText(/create-modulyard@latest studio-desk/)).toBeVisible();
});

test('a kit saves from its page with one button that then opens the list', async ({ page }) => {
  await page.goto('/kits/wholesale/');
  await page.getByRole('button', { name: 'Save for later' }).click();
  const saved = page.getByRole('link', { name: 'Saved, view list' });
  await expect(saved).toBeFocused();
  await expect(page.getByRole('button', { name: 'Save for later' })).toBeHidden();
  await page.reload();
  await saved.click();
  await expect(page.getByRole('article', { name: 'Wholesale', exact: true })).toBeVisible();
  for (const kit of ['retail', 'agency']) {
    await page.goto(`/kits/${kit}/`);
    await page.getByRole('button', { name: 'Save for later' }).click();
  }
  await page.goto('/kits/online-shop/');
  await expect(page.getByRole('link', { name: 'Saved list is full (3), view it' })).toBeVisible();
});

test('save and reopen a customized kit, workflow, and shortlist comparison', async ({ page }) => {
  await page.goto('/kits/build/?kit=retail');
  await page.getByLabel('App name').fill('Juniper Corner');
  await page.getByRole('checkbox', { name: 'Delivery', exact: true }).check();
  await page.getByText('Save, print, or share', { exact: true }).click();
  await page.getByRole('button', { name: 'Save this plan' }).click();
  await expect(page.getByText('Setup plan saved.')).toBeVisible();
  await page.getByRole('link', { name: 'Open saved kits' }).click();
  const saved = page.getByRole('article', { name: 'Retail shop', exact: true });
  await expect(saved.getByText(/Saved plan: Juniper Corner/)).toBeVisible();
  await saved.getByLabel('Workflow to try').fill('Check a sale that includes a delivery.');
  await saved.getByRole('checkbox', { name: 'Tried this workflow' }).check();
  await page.getByLabel('Add a starter kit').selectOption('agency');
  await page.getByRole('button', { name: 'Save kit', exact: true }).click();
  await page.reload();
  await expect(saved.getByLabel('Workflow to try')).toHaveValue('Check a sale that includes a delivery.');
  await expect(saved.getByRole('checkbox', { name: 'Tried this workflow' })).toBeChecked();
  await expect(page.getByRole('link', { name: 'Compare saved kits' })).toHaveAttribute('href', '/kits/compare/?kits=retail%2Cagency');
  await saved.getByRole('link', { name: /Open setup plan/ }).click();
  await expect(page.getByLabel('App name')).toHaveValue('Juniper Corner');
  await expect(page.getByRole('checkbox', { name: 'Delivery', exact: true })).toBeChecked();
  await expect(page.getByRole('link', { name: /Follow setup steps/ })).toHaveAttribute('href', '/how-it-works/kits/retail/');
});

test('an Online Shop practice checklist, sample download, and mixed scenario are usable', async ({ page }) => {
  await page.goto('/how-it-works/kits/online-shop/');
  await expect(page.getByRole('heading', { name: 'Online Shop first-run guide' })).toBeVisible();
  await expect(page.getByText(/--kit online-shop/)).toBeVisible();
  await page.getByRole('checkbox', { name: 'Publish one sample product' }).check();
  await page.reload();
  await expect(page.getByRole('status').filter({ hasText: '1 of 3 complete' })).toBeVisible();
  await page.getByRole('link', { name: /Get fictional customers and products/ }).click();
  const [download] = await Promise.all([
    page.waitForEvent('download'),
    page.getByRole('link', { name: /Download products and opening stock CSV/ }).click(),
  ]);
  expect(download.suggestedFilename()).toBe('products.csv');
  const path = await download.path();
  expect(await readFile(path, 'utf8')).toContain('DEMO-TOTE,Canvas tote,8.50,24');
  await page.goto('/kits/scenarios/');
  await page.getByRole('article', { name: 'Wholesale with a trade counter' }).getByRole('link', { name: /Customize this setup/ }).click();
  await expect(page.getByLabel('Starting kit')).toHaveValue('wholesale');
  await expect(page.getByRole('checkbox', { name: 'Point of sale', exact: true })).toBeChecked();
});

test('search understands alternate terms and preserves the content filter', async ({ page }) => {
  await page.goto('/search/?q=stocktake');
  const results = page.getByRole('region', { name: 'Search results' });
  await expect(results.getByRole('link').first()).toContainText('Count stock in a warehouse');
  await page.getByRole('searchbox').fill('cash register');
  await page.getByLabel('Content type').selectOption('Demo');
  await expect(results.getByRole('link').first()).toContainText('Retail checkout sandbox');
  await page.reload();
  await expect(page.getByLabel('Content type')).toHaveValue('Demo');
  await page.getByRole('searchbox').fill('client billing');
  await expect(results.getByRole('link').first()).toContainText('Agency billing sandbox');
  await page.getByLabel('Content type').selectOption('Guide');
  await page.getByRole('searchbox').fill('windows');
  await results.getByRole('link', { name: /Windows setup troubleshooting/ }).click();
  await expect(page.getByRole('heading', { name: 'Java version, Maven build, or IntelliJ imports' })).toBeVisible();
});

test('keyboard navigation and automated accessibility checks cover evaluation pages', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/');
  await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: 'Skip to main content' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page).toHaveURL(/#content$/);

  const surfaces = [
    ['/', 'One app for the whole business'],
    ['/how-it-works/go-live/', 'Make a backup and practise a restore'],
    ['/kits/find/', 'What kind of work do you do?'],
    ['/kits/build/', 'Your setup command'],
    ['/search/?q=count+stock', 'Search results'],
    ['/demo/wholesale-sandbox/', 'Sale summary'],
    ['/demo/retail-sandbox/', 'Sale summary'],
    ['/demo/agency-sandbox/', 'Billing summary'],
    ['/kits/shortlist/', 'Add a starter kit'],
  ];
  for (const [route, readyText] of surfaces) {
    await page.goto(route);
    if (route.startsWith('/search')) await page.getByRole('region', { name: readyText }).waitFor();
    else await page.getByText(readyText, { exact: true }).waitFor();
    const { violations } = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']).analyze();
    expect(violations.map(({ id, nodes }) => ({ id, elements: nodes.map(({ target }) => target) })), route).toEqual([]);
    expect(await page.evaluate(() => document.documentElement.scrollWidth), route).toBe(390);
  }

  await page.goto('/demo/#wholesale-payment');
  const callout = page.getByRole('link', { name: 'Show outstanding balance' });
  await callout.focus();
  await page.keyboard.press('Enter');
  const viewer = page.getByRole('dialog');
  await expect(viewer.getByRole('button', { name: 'Close' })).toBeFocused();
  const { violations } = await new AxeBuilder({ page }).include('[data-screenshot-viewer]').withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']).analyze();
  expect(violations.map(({ id }) => id)).toEqual([]);
  await page.keyboard.press('Escape');
  await expect(callout).toBeFocused();
});

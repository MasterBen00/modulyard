import AxeBuilder from '@axe-core/playwright';
import { expect, test } from '@playwright/test';

test('visitors find the update steps in the documentation', async ({ page }) => {
  await page.goto('/docs/');
  await page.getByRole('link', { name: 'Update my app to the latest version' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Update or change your app' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Get the latest version' })).toBeInViewport();
  await expect(page.getByText('node cli/modulyard.mjs upgrade --apply').first()).toBeVisible();
  await expect(page.getByRole('button', { name: 'Copy' }).first()).toBeVisible();
});

test('the documentation can be searched', async ({ page }) => {
  await page.goto('/docs/');
  await page.getByRole('searchbox').fill('backups');
  await page.getByRole('button', { name: 'Search' }).click();
  await page.getByRole('link', { name: /Put it on a server/ }).click();
  await expect(page).toHaveURL(/\/docs\/on-a-server\/$/);
});

test('documentation pages show their pictures, fit a phone, and pass accessibility checks', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  for (const path of ['/docs/', '/docs/sell/', '/docs/architecture/', '/docs/modules/website-store/']) {
    await page.goto(path);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth), path).toBe(true);
    expect((await new AxeBuilder({ page }).analyze()).violations.map(({ id, nodes }) => [id, nodes[0].html]), path).toEqual([]);
  }
  await page.goto('/docs/sell/');
  const picture = page.locator('.docs-text img').first();
  await picture.scrollIntoViewIfNeeded();
  await expect.poll(() => picture.evaluate((image) => image.naturalWidth)).toBeGreaterThan(100);
});

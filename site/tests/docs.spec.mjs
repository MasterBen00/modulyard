import AxeBuilder from '@axe-core/playwright';
import { expect, test } from '@playwright/test';

test('visitors find the update steps in the documentation', async ({ page }) => {
  await page.goto('/docs/');
  await page.getByRole('link', { name: /^Update your app/ }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Update or change your app' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Get the latest version' })).toBeInViewport();
  await expect(page.getByText('node cli/modulyard.mjs upgrade --apply').first()).toBeVisible();
  await expect(page.getByRole('button', { name: 'Copy' }).first()).toBeVisible();
  await expect(page.getByRole('navigation', { name: 'Documentation' }).getByRole('link', { name: 'Update or change your app' })).toHaveAttribute('aria-current', 'page');
});

test('the contents on the right follow the reader', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/docs/email/');
  const parts = page.getByRole('navigation', { name: 'On this page' });
  await parts.getByRole('link', { name: '4. Test it' }).click();
  await expect(page.getByRole('heading', { name: '4. Test it' })).toBeInViewport();
  await expect(parts.getByRole('link', { name: '4. Test it' })).toHaveAttribute('aria-current', 'true');
});

test('quick search works with the keyboard from any page', async ({ page }) => {
  await page.goto('/kits/');
  await page.keyboard.press('Control+k');
  const search = page.getByRole('combobox', { name: 'Search everything' });
  await expect(search).toBeFocused();
  await search.fill('zznothinghere');
  await expect(page.getByText('Nothing found for')).toBeVisible();
  await search.fill('send real email');
  await expect(page.getByRole('option').first()).toContainText('Send real email');
  await expect(page.getByRole('option').first()).toHaveAttribute('aria-selected', 'true');
  expect((await new AxeBuilder({ page }).include('[data-quick-dialog]').analyze()).violations.map(({ id }) => id)).toEqual([]);
  await page.keyboard.press('ArrowDown');
  await expect(page.getByRole('option').nth(1)).toHaveAttribute('aria-selected', 'true');
  await page.keyboard.press('ArrowUp');
  await page.keyboard.press('Enter');
  await expect(page).toHaveURL(/\/docs\/email\/$/);
});

test('the dark look stays on the next page and can be read', async ({ page }) => {
  await page.goto('/');
  await page.getByRole('button', { name: 'Change between light and dark' }).click();
  for (const path of ['/', '/docs/', '/docs/architecture/', '/docs/email/', '/kits/', '/modules/', '/demo/', '/how-it-works/', '/kits/build/', '/kits/compare/']) {
    await page.goto(path);
    expect(await page.evaluate(() => document.documentElement.dataset.theme), path).toBe('dark');
    expect((await new AxeBuilder({ page }).withRules(['color-contrast']).analyze()).violations.flatMap(({ nodes }) => nodes.map(({ html }) => html)), path).toEqual([]);
  }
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

test('pictures of the app follow the look of the site', async ({ page }) => {
  for (const look of ['dark', 'light']) {
    await page.emulateMedia({ colorScheme: look });
    for (const path of ['/', '/demo/', '/demo/roles/', '/case-study/', '/docs/set-up/', '/docs/sell/', '/docs/your-first-day/']) {
      await page.goto(path);
      const pictures = page.locator('.shot-light, .shot-dark').filter({ visible: true });
      expect(await pictures.count(), path).toBeGreaterThan(0);
      for (const picture of await pictures.all()) {
        await picture.scrollIntoViewIfNeeded();
        await expect(picture).toHaveClass(new RegExp(`shot-${look}`));
        await expect.poll(() => picture.evaluate((image) => image.complete && image.naturalWidth), await picture.getAttribute('src')).toBeGreaterThan(0);
        const { drawn, given } = await picture.evaluate((image) => ({ drawn: image.naturalWidth / image.naturalHeight, given: Number(image.getAttribute('width')) / Number(image.getAttribute('height')) }));
        expect(Math.abs(drawn - given), await picture.getAttribute('src')).toBeLessThan(0.01);
      }
    }
  }
  await page.emulateMedia({ colorScheme: 'dark' });
  await page.goto('/');
  await page.getByRole('link', { name: 'View screenshot', exact: true }).click();
  await expect(page.getByRole('dialog', { name: 'Sales order preview' }).getByRole('img')).toHaveAttribute('src', /sales-order-dark\.webp$/);
});

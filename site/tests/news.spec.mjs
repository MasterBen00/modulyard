import { readFileSync } from 'node:fs';
import AxeBuilder from '@axe-core/playwright';
import { expect, test } from '@playwright/test';

const { foundation } = JSON.parse(readFileSync(new URL('../../modulyard.json', import.meta.url), 'utf8'));

test('visitors find the newest version from the home page and the footer', async ({ page }) => {
  await page.goto('/');
  await page.getByRole('link', { name: `New in ${foundation}` }).click();
  await expect(page.getByRole('heading', { level: 1, name: "What's new" })).toBeVisible();
  await expect(page.getByRole('heading', { level: 2 }).first()).toHaveText(`Version ${foundation}`);
  await page.getByRole('contentinfo').getByRole('link', { name: 'Ready for your country' }).click();
  await expect(page.getByRole('row', { name: /^India/ })).toContainText('GST');
  await expect(page.getByText('No accountant or lawyer has checked these rules')).toBeVisible();
});

test('the home page shows the connections and how to look around', async ({ page, request }) => {
  await page.goto('/');
  await expect(page.getByText('Stripe Terminal')).toBeVisible();
  await expect(page.getByText('not with live accounts')).toBeVisible();
  const command = await page.locator('.home-try-commands pre').first().innerText();
  const file = new URL(/https:\S+/.exec(command)[0]).pathname;
  const text = await (await request.get(file)).text();
  expect(text).toContain('name: modulyard-try');
  // What the page tells people to use is what the file really has.
  for (const told of ['8099', 'owner@modulyard.test', 'try-modulyard']) expect(text).toContain(told);
});

test('links to our own pages on the new parts all work', async ({ page, request }) => {
  const links = new Set();
  for (const path of ['/', '/whats-new/', '/your-country/', '/gallery/', '/get-help/']) {
    await page.goto(path);
    for (const href of await page.locator('a[href^="/"]').evaluateAll((all) => all.map((a) => a.getAttribute('href')))) links.add(href.split('#')[0]);
  }
  for (const href of links) expect((await request.get(href)).status(), href).toBe(200);
});

test('visitors find a module in the gallery, and the commands find the same one', async ({ page, request }) => {
  await page.goto('/');
  await page.getByRole('contentinfo').getByRole('link', { name: 'Module gallery' }).click();
  await page.getByRole('searchbox').fill('permit plate');
  await expect(page.getByRole('status').filter({ hasText: 'module' })).toHaveText('1 module');
  const card = page.getByRole('article').filter({ visible: true });
  await expect(card.getByRole('heading', { level: 2 })).toHaveText('Car parking');
  await card.getByText('What is in it').click();
  await expect(card.getByText('Steps: Inside → Paid → Gone')).toBeVisible();
  const name = /--plan (\w+)/.exec(await card.locator('pre').innerText())[1];
  expect((await (await request.get(`/gallery/plans/${name}.json`)).json()).title).toBe('Car parking');
  const { plans } = await (await request.get('/gallery/modules.json')).json();
  expect(plans.find((plan) => plan.name === name).needs).toEqual(['contacts']);
  await page.getByRole('searchbox').fill('nothing like this');
  await page.getByRole('button', { name: 'Clear filters' }).click();
  await expect(page.getByRole('article').filter({ visible: true })).toHaveCount(plans.length);
});

for (const [look, width] of [['light', 1280], ['dark', 1280], ['light', 375]]) {
  test(`the new pages can be read by everybody: ${look}, ${width} wide`, async ({ page }) => {
    await page.emulateMedia({ colorScheme: look });
    await page.setViewportSize({ width, height: 850 });
    for (const path of ['/', '/whats-new/', '/your-country/', '/gallery/', '/get-help/']) {
      await page.goto(path);
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth), path).toBe(true);
      expect((await new AxeBuilder({ page }).analyze()).violations.map(({ id, nodes }) => [id, nodes[0].html]), path).toEqual([]);
    }
  });
}

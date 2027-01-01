import { readFileSync } from 'node:fs';
import { expect, test } from '@playwright/test';

const kits = JSON.parse(readFileSync(new URL('../src/data/kits.json', import.meta.url), 'utf8'));

test('a shopper can run a Retail cash sale and close the shift', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/demo/');
  await page.getByRole('link', { name: /Try a Retail checkout/ }).click();
  await page.getByRole('button', { name: 'Open shift' }).click();
  const pay = page.getByRole('button', { name: 'Finish cash sale' });
  await expect(pay).toBeDisabled();
  await page.getByRole('button', { name: 'Add Coffee beans' }).click();
  await page.getByRole('button', { name: 'Add Tea tin' }).click();
  const coffee = page.getByRole('listitem').filter({ has: page.getByRole('button', { name: 'Add Coffee beans' }) });
  await expect(coffee).toContainText('12 in stock');
  await page.getByLabel('Cash received (USD)').fill('20');
  await pay.click();
  await expect(page.getByRole('alert')).toHaveText('Enter at least $20.25 to finish the sale.');
  await page.getByLabel('Cash received (USD)').fill('25');
  await pay.click();
  await expect(page.getByRole('heading', { name: 'Sales receipt' })).toBeVisible();
  await expect(page.locator('[data-retail-change]')).toHaveText('$4.75');
  await expect(coffee).toContainText('11 in stock');
  await expect(page.locator('[data-retail-drawer]')).toHaveText('$70.25');
  await page.getByRole('button', { name: 'Close shift' }).click();
  await expect(page.getByRole('heading', { name: 'Shift closed' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Use the Retail shop kit' })).toHaveAttribute('href', '/how-it-works/retail/#retail-first-run');
  await page.getByRole('button', { name: 'Start over' }).click();
  await expect(page.getByRole('button', { name: 'Open shift' })).toBeVisible();
  await expect(page.locator('[data-retail-total]')).toHaveText('$0.00');
});

test('walkthrough callouts open and center the matching field', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/demo/#wholesale-payment');
  const openBalance = page.getByRole('link', { name: 'Show outstanding balance' });
  await openBalance.click();
  const viewer = page.getByRole('dialog', { name: 'INV-2026-0032' });
  await expect(viewer.getByText('Highlighted: outstanding balance')).toBeVisible();
  await expect(viewer.getByRole('button', { name: 'Fit to screen' })).toBeEnabled();
  const visible = () => viewer.locator('[data-viewer-highlight]').evaluate((mark) => {
    const region = mark.getBoundingClientRect();
    const stage = mark.parentElement.getBoundingClientRect();
    return region.width > 0 && region.height > 0 && region.x >= stage.x && region.right <= stage.right && region.y >= stage.y && region.bottom <= stage.bottom;
  });
  await expect.poll(visible).toBe(true);
  await viewer.getByRole('button', { name: 'Fit to screen' }).click();
  await expect.poll(visible).toBe(true);
  await page.keyboard.press('Escape');
  await expect(openBalance).toBeFocused();

  await page.goto('/demo/#agency-invoice');
  await page.getByRole('link', { name: 'Show draft invoice total' }).click();
  await expect(page.getByRole('dialog', { name: 'Cafe website invoice draft' }).getByText('Highlighted: draft invoice total')).toBeVisible();
});

test('finder recommendations open the builder with the matching kit loaded', async ({ page }) => {
  await page.goto('/kits/find/');
  await page.getByRole('radio', { name: /Provide a service or teach/ }).check();
  await page.getByRole('button', { name: 'Continue' }).click();
  await page.getByRole('radio', { name: 'They hire us for projects' }).check();
  await page.getByRole('button', { name: 'Continue' }).click();
  await page.getByRole('radio', { name: 'Track billable time and invoice clients' }).check();
  await page.getByRole('button', { name: 'See my kit' }).click();
  await page.getByRole('region', { name: 'Agency', exact: true }).getByRole('link', { name: 'Customize this recommendation' }).click();
  await expect(page.getByLabel('Starting kit')).toHaveValue('agency');
  await expect(page.locator('[data-builder-command] code')).toContainText('--kit agency');
});

test('screenshots fit on mobile and can be zoomed in place', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/');
  const trigger = page.getByRole('link', { name: 'View screenshot', exact: true });
  const preview = page.locator('.hero-window-image');
  await expect.poll(() => preview.evaluate((node) => node.scrollWidth - node.clientWidth)).toBe(0);
  await trigger.click();
  const viewer = page.getByRole('dialog', { name: 'Sales order preview' });
  const stage = viewer.getByRole('region', { name: 'Screenshot preview' });
  await expect(viewer).toBeVisible();
  await expect(viewer.getByRole('button', { name: 'Close' })).toBeFocused();
  await expect(viewer.getByRole('button', { name: 'Zoom in' })).toBeEnabled();
  await expect.poll(() => stage.evaluate((node) => node.scrollWidth - node.clientWidth)).toBe(0);
  await viewer.getByRole('button', { name: 'Zoom in' }).click();
  await expect.poll(() => stage.evaluate((node) => node.scrollWidth - node.clientWidth)).toBeGreaterThan(0);
  await viewer.getByRole('button', { name: 'Fit to screen' }).click();
  await expect.poll(() => stage.evaluate((node) => node.scrollWidth - node.clientWidth)).toBe(0);
  await page.keyboard.press('Escape');
  await expect(viewer).toBeHidden();
  await expect(trigger).toBeFocused();

  await page.goto('/demo/#wholesale-payment');
  await page.getByRole('link', { name: 'View screenshot of INV-2026-0032' }).click();
  const invoice = page.getByRole('dialog', { name: 'INV-2026-0032' });
  await expect(invoice.getByRole('img', { name: /Settled invoice/ })).toBeVisible();
  await invoice.getByRole('button', { name: 'Close' }).click();
  await expect(invoice).toBeHidden();
});

test('compare any two or three kits and restore the selection from the URL', async ({ page }) => {
  await page.goto('/kits/compare/');
  const table = page.getByRole('table');
  await expect(table.getByRole('columnheader')).toHaveText(['What to compare', 'Wholesale', 'Retail shop', 'Online shop']);
  const picker = page.getByRole('group', { name: 'Choose kits to compare' });
  await expect(picker.getByRole('checkbox')).toHaveCount(kits.length);
  const select = (name) => picker.getByRole('checkbox', { name, exact: true });
  await select('Agency').click();
  await expect(select('Agency')).not.toBeChecked();
  await expect(picker.getByRole('status')).toHaveText('Deselect a kit before adding another.');

  await select('Online shop').uncheck();
  await expect(page.getByRole('heading', { name: 'Included in both kits' })).toBeVisible();
  await select('Retail shop').click();
  await expect(select('Retail shop')).toBeChecked();
  await expect(picker.getByRole('status')).toHaveText('Keep at least two kits selected.');
  await select('Agency').check();
  await select('Wholesale').uncheck();
  await select('Courier company').check();
  await expect(table.getByRole('columnheader')).toHaveText(['What to compare', 'Retail shop', 'Agency', 'Courier company']);
  await expect(page).toHaveURL(/kits=retail%2Cagency%2Ccourier$/);
  await page.reload();
  await expect(table.getByRole('rowheader', { name: 'Typical workflow' }).locator('..')).toContainText('Reconcile cash');

  await page.setViewportSize({ width: 390, height: 844 });
  await expect(table).toBeHidden();
  await expect(page.getByRole('article', { name: 'Courier company' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Use the Agency kit' })).toHaveAttribute('href', '/how-it-works/?kit=agency#generate');
  await picker.getByRole('button', { name: 'Reset to default kits' }).click();
  await expect(page.getByRole('article', { name: 'Online shop' })).toBeVisible();
  await expect(page.getByRole('article', { name: 'Agency' })).toBeHidden();
  await expect(page).toHaveURL(/\/kits\/compare\/$/);
});

test('the Wholesale sandbox reserves, ships, and settles a sample sale', async ({ page }) => {
  await page.goto('/demo/');
  await page.getByRole('link', { name: /Try a Wholesale sale/ }).click();
  await expect(page.getByRole('heading', { name: 'Try a Wholesale sale' })).toBeVisible();
  const canvas = page.getByRole('spinbutton', { name: 'Quantity for Canvas tote' });
  const display = page.getByRole('spinbutton', { name: 'Quantity for Counter display' });
  const product = page.locator('[data-sandbox-product]').filter({ has: canvas });
  await canvas.fill('25');
  await page.getByRole('button', { name: 'Create quote' }).click();
  await expect(page.getByRole('heading', { name: 'Create quote' })).toBeVisible();
  await canvas.fill('0');
  await display.fill('0');
  await page.getByRole('button', { name: 'Create quote' }).click();
  await expect(page.getByRole('alert')).toHaveText('Add at least one item to create a quote.');

  await canvas.fill('3');
  await page.getByRole('button', { name: 'Create quote' }).click();
  await expect(page.getByRole('status')).toContainText('Quote created');
  await expect(canvas).toBeDisabled();
  await page.getByRole('button', { name: 'Confirm order' }).click();
  await expect(product).toContainText('24 on hand');
  await expect(product).toContainText('3 reserved');
  await page.getByRole('button', { name: 'Ship stock' }).click();
  await expect(product).toContainText('21 on hand');
  await expect(product).toContainText('0 reserved');
  await expect(page.locator('[data-sandbox-value="balance"]')).toHaveText('$25.50');
  await page.getByRole('button', { name: 'Record payment' }).click();
  await expect(page.locator('[data-sandbox-value="invoice"]')).toHaveText('Settled');
  await expect(page.locator('[data-sandbox-value="balance"]')).toHaveText('$0.00');
  await expect(page.getByRole('link', { name: 'Use the Wholesale kit' })).toHaveAttribute('href', '/how-it-works/?kit=wholesale#generate');
  await page.getByRole('button', { name: 'Start over' }).click();
  await expect(canvas).toHaveValue('4');
  await expect(product).toContainText('24 on hand');
});

test('site search brings visitors to tasks and installation answers', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/');
  await page.getByRole('link', { name: 'Search site' }).click();
  const search = page.getByRole('searchbox', { name: 'What do you want to do?' });
  const results = page.getByRole('region', { name: 'Search results' });

  await search.fill('how do I count stock');
  await expect(results.getByRole('link').first()).toContainText('Count stock in a warehouse');
  await results.getByRole('link').first().click();
  await expect(page).toHaveURL(/\/workflows\/#stock-count$/);
  await expect(page.locator('#stock-count details')).toHaveAttribute('open', '');

  await page.getByRole('link', { name: 'Search site' }).click();
  await page.getByRole('link', { name: 'send a quote', exact: true }).click();
  await results.getByRole('link').first().click();
  await expect(page).toHaveURL(/\/demo\/#wholesale-quote$/);
  await expect(page.getByRole('heading', { name: 'Agree on the quote' })).toBeVisible();

  await page.getByRole('link', { name: 'Search site' }).click();
  await search.fill('import customers');
  await results.getByRole('link').first().click();
  await expect(page).toHaveURL(/\/how-it-works\/migration\/#customers$/);
  await expect(page.getByRole('heading', { name: 'Customers', exact: true })).toBeVisible();

  await page.getByRole('link', { name: 'Search site' }).click();
  await search.fill('zznothinghere');
  await expect(results.getByRole('status')).toHaveText('0 results');
  await search.fill('is it free');
  await expect(results.getByRole('link', { name: /What does Modulyard cost/ })).toBeVisible();
  await search.fill('source code');
  await results.getByRole('link', { name: /Do I get the source code/ }).click();
  await expect(page).toHaveURL(/\/how-it-works\/faq\/#source-code$/);
  await expect(page.getByRole('heading', { name: 'Who handles backups?' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'How are updates applied?' })).toBeVisible();
});

test('every kit page has a video that plays', async ({ page }) => {
  for (const { id } of kits) {
    await page.goto(`/kits/${id}/`);
    const video = page.locator('#video video');
    for (const address of [await page.locator('#video .film-cover img').getAttribute('src'), await video.locator('source').getAttribute('src')]) {
      expect((await page.request.head(address)).status(), address).toBe(200);
    }
  }
  await page.getByRole('link', { name: /Watch the video/ }).click();
  await expect.poll(() => page.locator('#video video').evaluate((video) => video.currentTime)).toBeGreaterThan(0.2);
});

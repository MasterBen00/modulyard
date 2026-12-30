import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('a customer chooses when to collect an order', async ({ page, browser }, info) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const unit = (await (await page.request.get('/api/records/catalogue.unit/options?search=')).json())[0].id
  const pizza = unique('Pizza')
  const item = await create(page, 'catalogue.item', { name: pizza, kind: 'SERVICE', state: 'ACTIVE', unitId: unit, salesPrice: 12 })
  await create(page, 'website.product', { itemId: item, online: true })
  const place = unique('Side door')
  const way = await create(page, 'website.delivery_way', { name: place, kind: 'COLLECT', place: 'Side street 4', times: true, opens: '00:00', closes: '23:30', stepMinutes: 30, leadMinutes: 30, daysAhead: 2, most: 5 })

  const context = await browser.newContext({ ...info.project.use, storageState: undefined })
  const site = new URL('/s/bright-studio', page.url()).href
  await context.request.post(`${site}/basket`, { form: { item, quantity: '1' } })
  await context.request.post(`${site}/checkout`, { form: { name: unique('Mira'), email: `mira-${Date.now()}@example.test`, phone: '+880 1711 000000', kind: 'COLLECT' } })
  const shop = await context.newPage()
  await shop.goto(`${site}/checkout/delivery`)
  await shop.getByText(place).first().click()
  const time = shop.locator(`#at-${way}`)
  await expect(time).toBeVisible()
  await time.selectOption({ index: 3 })
  await noSidewaysScroll(shop)
  await shop.screenshot({ path: `test-results/shots/collect-time-${info.project.name}.png`, fullPage: true })
  await shop.locator('main form').getByRole('button').last().click()
  await expect(shop).toHaveURL(/\/checkout\/pay/)
  await context.close()
  // Other tests of the store should not meet this place.
  await page.request.post(`/api/records/website.delivery_way/${way}/archive`, { headers: { 'X-XSRF-TOKEN': decodeURIComponent((await page.context().cookies()).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '') } })
})

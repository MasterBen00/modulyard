import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('goods are received without a connection', async ({ page, context }, info) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const who = unique('Mill'), name = unique('Rope'), code = unique('R').replace(' ', '')
  const trader = await create(page, 'contacts.contact', { name: who, kind: 'ORGANISATION', supplier: true })
  const store = await create(page, 'inventory.warehouse', { name: unique('Barn') })
  const unit = await create(page, 'catalogue.unit', { name: unique('Coil'), symbol: 'c', decimals: 0 })
  const item = await create(page, 'catalogue.item', { name, code, kind: 'GOODS', unitId: unit, state: 'ACTIVE' })
  // An early day, so it is at the top of the list.
  const receipt = await create(page, 'inventory.receipt', { contactId: trader, warehouseId: store, date: '2020-01-02', lines: [{ itemId: item, quantity: 2, cost: 3 }] })
  await page.goto('/warehouse')
  await page.getByRole('button', { name: new RegExp(who) }).click()
  await context.setOffline(true)
  const box = page.getByRole('region', { name: 'Scan' }).getByRole('textbox')
  for (let i = 0; i < 2; i++) { await box.fill(code.toLowerCase()); await box.press('Enter') }
  await expect(page.getByLabel(`Receive: ${name}`)).toHaveValue('2')
  await box.fill('unknown'); await box.press('Enter')
  await expect(page.getByText('unknown is not on this list.')).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/warehouse-${info.project.name}.png` })
  await page.getByRole('button', { name: 'Receive these goods' }).click()
  await expect(page.getByRole('button', { name: new RegExp(who) })).toHaveCount(0)
  await context.setOffline(false)
  await expect.poll(async () => (await (await page.request.get(`/api/records/inventory.receipt/${receipt}`)).json()).record.values.state, { timeout: 20_000 }).toBe('DONE')
})

import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('goods are received by scanning, delivered, and seen on the item', async ({ page }) => {
  test.setTimeout(90_000)
  await page.goto('/')
  const code = String(Math.floor(Math.random() * 1e9) + 1e9)
  const name = unique('Kettle')
  const unit = await create(page, 'catalogue.unit', { name: unique('Unit'), symbol: 'pc', decimals: 0 })
  const item = await create(page, 'catalogue.item', { name, kind: 'GOODS', state: 'ACTIVE', unitId: unit, barcode: code, salesPrice: 30, cost: 12 })
  const trader = await create(page, 'contacts.contact', { name: unique('Trader'), kind: 'ORGANISATION', customer: true, supplier: true })
  const store = await create(page, 'inventory.warehouse', { name: unique('Store') })
  const receipt = await create(page, 'inventory.receipt', { contactId: trader, warehouseId: store, lines: [{ itemId: item, quantity: 3, cost: 12 }] })

  await page.goto(`/r/inventory.receipt/${receipt}`)
  await page.getByRole('link', { name: 'Scan the goods' }).click()
  const box = page.getByLabel('Scan or type a code')
  await box.fill('nothing-has-this')
  await box.press('Enter')
  await expect(page.getByText('Nothing here has the code nothing-has-this.')).toBeVisible()
  for (let i = 1; i <= 3; i++) {
    await box.fill(code)
    await box.press('Enter')
    await expect(page.getByText(`${name}: ${i}`)).toBeVisible()
  }
  await noSidewaysScroll(page)
  await page.getByRole('button', { name: 'Receive what was scanned' }).click()
  await expect(page.getByRole('heading', { level: 1 })).toContainText(/GRN-/)

  const delivery = await create(page, 'inventory.delivery', { contactId: trader, warehouseId: store, lines: [{ itemId: item, quantity: 2 }] })
  await page.goto(`/r/inventory.delivery/${delivery}`)
  await page.getByRole('button', { name: 'Reserve goods' }).click()
  await expect(page.getByText('Ready to pick').first()).toBeVisible()
  await page.getByRole('link', { name: 'Pick list' }).click()
  await expect(page.getByRole('cell', { name })).toBeVisible()

  await page.goto(`/r/catalogue.item/${item}`)
  const stock = page.getByLabel('Stock', { exact: true })
  await expect(stock.getByText('3 on hand, 2 promised')).toBeVisible()
  await noSidewaysScroll(page)
  await stock.getByRole('link', { name: 'Labels' }).click()
  await expect(page.getByLabel('Preview').locator('svg rect').first()).toBeVisible()
  await noSidewaysScroll(page)
  await page.goto('/inventory/settings')
  await expect(page.getByText('Goods have moved already')).toBeVisible()
  await noSidewaysScroll(page)
})

test('a vehicle comes to a loading door and leaves', async ({ page }, info) => {
  await page.goto('/')
  const warehouse = await create(page, 'inventory.warehouse', { name: unique('Yard') })
  const door = await create(page, 'inventory.dock', { name: unique('Door'), warehouseId: warehouse })
  await create(page, 'inventory.dock_visit', { dockId: door, purpose: 'IN', startsAt: new Date().toISOString(), vehicle: 'AB 12 CD' })
  await page.goto(`/inventory/docks?warehouse=${warehouse}`)
  const visit = page.getByRole('listitem').filter({ hasText: 'AB 12 CD' })
  await visit.getByRole('button', { name: 'It is here' }).click()
  await visit.getByRole('button', { name: 'Begin' }).click()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/docks-${info.project.name}.png` })
  await visit.getByRole('button', { name: 'It left' }).click()
  await expect(visit.getByText('Left', { exact: true })).toBeVisible()
})

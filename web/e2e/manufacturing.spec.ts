import { expect, type Page, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

async function act(page: Page, type: string, id: string, action: string) {
  await page.goto(`/r/${type}/${id}`)
  await page.getByRole('button', { name: action, exact: true }).click()
}

async function receive(page: Page, id: string) {
  await act(page, 'inventory.receipt', id, 'Receive')
  await page.getByRole('dialog').getByRole('button', { name: 'Receive' }).click()
  await expect(page.getByText('Received', { exact: true }).first()).toBeVisible()
}

/** A product with one material in stock and a list in use. */
async function workshop(page: Page) {
  await page.goto('/')
  const unit = await create(page, 'catalogue.unit', { name: unique('Piece'), symbol: 'pc', decimals: 0 })
  const goods = { kind: 'GOODS', state: 'ACTIVE', unitId: unit }
  const names = { wood: unique('Oak'), stool: unique('Stool') }
  const wood = await create(page, 'catalogue.item', { ...goods, name: names.wood, cost: 5 })
  const stool = await create(page, 'catalogue.item', { ...goods, name: names.stool })
  const store = await create(page, 'inventory.warehouse', { name: unique('Workshop') })
  const centre = await create(page, 'manufacturing.work_centre', { name: unique('Bench'), labourRate: 60 })
  await create(page, 'manufacturing.scrap_reason', { name: unique('Cracked') })
  const receipt = await create(page, 'inventory.receipt', { kind: 'OPENING', warehouseId: store, lines: [{ itemId: wood, quantity: 50, cost: 5 }] })
  await receive(page, receipt)
  const list = await create(page, 'manufacturing.material_list', { itemId: stool, lines: [{ itemId: wood, quantity: 4 }], steps: [{ name: 'Saw', centreId: centre, runMinutes: 5, instructions: 'Mind your fingers.' }, { name: 'Glue', centreId: centre, runMinutes: 2 }] })
  return { names, wood, stool, store, list }
}

test('a released order can be made larger and smaller', async ({ page }) => {
  const { stool, store, list } = await workshop(page)
  await act(page, 'manufacturing.material_list', list, 'Take into use')
  await expect(page.getByRole('link', { name: 'Make some' })).toBeVisible()
  const order = await create(page, 'manufacturing.order', { itemId: stool, quantity: 5, warehouseId: store })
  await act(page, 'manufacturing.order', order, 'Release')
  await expect(page.getByLabel('Materials in stock')).toContainText('of 20')
  await page.getByRole('button', { name: 'Change quantity' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('Make, in pc').fill('0')
  await dialog.getByRole('button', { name: 'Change', exact: true }).click()
  await expect(dialog).toContainText('Enter an amount above zero.')
  await dialog.getByLabel('Make, in pc').fill('7')
  await noSidewaysScroll(page)
  await dialog.getByRole('button', { name: 'Change', exact: true }).click()
  await expect(dialog).toBeHidden()
  await expect(page.getByLabel('Materials in stock')).toContainText('of 28')
  await expect(page.getByLabel('Progress')).toContainText('of 7')
})

test('from a material list to finished goods, on the floor', async ({ page }, info) => {
  test.setTimeout(120_000)
  const { names, stool, store, list } = await workshop(page)
  await page.goto(`/r/manufacturing.material_list/${list}`)
  // 4 wood at 5, and 7 minutes at 60 an hour.
  await expect(page.getByLabel('What it should cost')).toContainText('Materials')
  await page.getByRole('button', { name: 'Take into use' }).click()
  await expect(page.getByRole('link', { name: 'Make some' })).toBeVisible()
  await noSidewaysScroll(page)

  await create(page, 'inventory.reorder_rule', { itemId: stool, warehouseId: store, atLeast: 2, fillTo: 6 })
  await page.goto('/manufacturing/to-make')
  const row = page.getByRole('listitem').filter({ hasText: names.stool })
  await expect(row.getByLabel(`How many ${names.stool}`)).toHaveValue('6')
  await noSidewaysScroll(page)
  for (const box of await page.getByRole('checkbox', { name: /^Make / }).all()) await box.uncheck()
  await row.getByRole('checkbox').check()
  await page.getByRole('button', { name: 'Plan one order' }).click()
  await expect(row).toHaveCount(0)

  const order = await page.evaluate(async (item) => {
    const token = decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '')
    const found = await fetch('/api/records/manufacturing.order/find', { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': token }, body: JSON.stringify({ filters: [{ field: 'itemId', operator: 'is', value: item }] }) })
    return (await found.json()).rows[0].id as string
  }, stool)
  await act(page, 'manufacturing.order', order, 'Release')
  await expect(page.getByLabel('Materials in stock')).toContainText('kept for this order')
  await noSidewaysScroll(page)

  await page.getByLabel('Steps', { exact: true }).getByRole('link', { name: '1. Saw' }).click()
  await expect(page.getByText('Mind your fingers.')).toBeVisible()
  // Somebody works on one thing at a time, and the phone run is the same person.
  if (info.project.name === 'desktop') {
    await page.getByRole('button', { name: 'Start', exact: true }).click()
    await expect(page.getByLabel('Your time')).toHaveText('0:00')
    await page.goto('/manufacturing/floor')
    await expect(page.getByText(/You are working on/)).toBeVisible()
    await noSidewaysScroll(page)
    await page.getByText(/You are working on/).click()
    await page.getByRole('button', { name: 'Pause' }).click()
  }
  await page.getByRole('main').getByRole('button', { name: 'Report' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('Went wrong', { exact: true }).fill('1')
  await dialog.getByLabel('Went wrong', { exact: true }).blur()
  await expect(dialog.getByLabel('Good, in pc')).toHaveValue('5')
  await dialog.getByRole('button', { name: 'Report' }).click()
  await expect(dialog.getByText('Say what went wrong.')).toBeVisible()
  await dialog.getByLabel('Note').fill('A knot in the wood')
  await dialog.getByRole('button', { name: 'Report' }).click()
  await expect(page.getByText('This step is done.')).toBeVisible()

  await page.goto(`/r/manufacturing.order/${order}`)
  await page.getByRole('link', { name: '2. Glue' }).click()
  await page.getByRole('button', { name: 'Add time I forgot to start' }).click()
  await dialog.getByLabel('Minutes you worked').fill('12')
  await dialog.getByRole('button', { name: 'Add' }).click()
  await expect(dialog).toHaveCount(0)
  await page.getByRole('main').getByRole('button', { name: 'Report' }).click()
  await dialog.getByRole('button', { name: 'Report' }).click()
  await noSidewaysScroll(page)
  await page.getByRole('button', { name: 'Finish order' }).click()
  await expect(page.getByRole('button', { name: 'Finish order' })).toHaveCount(0)

  await page.goto(`/r/manufacturing.order/${order}`)
  await expect(page.getByLabel('Progress')).toContainText('5 of 6 pc made, 1 went wrong')
  const cost = page.getByLabel('Cost', { exact: true })
  await expect(cost).toContainText('In what went wrong')
  await expect(cost).not.toContainText('Not finished yet')
  await cost.getByRole('button', { name: 'Every material and minute' }).click()
  await expect(dialog).toContainText(names.wood)
  await expect(dialog).toContainText('Labour, Glue')
})

test('goods that wait for a check, and materials taken by hand', async ({ page }) => {
  test.setTimeout(120_000)
  const { names, wood, stool, store, list } = await workshop(page)
  await create(page, 'manufacturing.quality_plan', { name: unique('Oak check'), itemId: wood, moment: 'RECEIPT', questions: [{ question: 'Dry?' }, { question: 'Width in cm', least: 9, most: 11 }] })
  const supplier = await create(page, 'contacts.contact', { name: unique('Forest'), kind: 'ORGANISATION', supplier: true })
  const receipt = await create(page, 'inventory.receipt', { kind: 'SUPPLIER', contactId: supplier, warehouseId: store, lines: [{ itemId: wood, quantity: 10, cost: 5 }] })
  await receive(page, receipt)
  await page.goto('/r/manufacturing.quality_check')
  await page.getByRole('searchbox').or(page.getByPlaceholder(/Search/)).last().waitFor()
  await page.getByRole('row', { name: new RegExp(names.wood) }).getByRole('link').first().click()
  const decide = page.getByLabel('Decide', { exact: true })
  await decide.getByLabel('Yes').check()
  await decide.getByLabel('Width in cm').fill('12')
  await expect(decide.getByText('Something is not as it should be.')).toBeVisible()
  await decide.getByLabel('Throw away').fill('3')
  await expect(decide.getByText('7 will be accepted.')).toBeVisible()
  await decide.getByLabel('Note').fill('Too wide')
  await noSidewaysScroll(page)
  await decide.getByRole('button', { name: 'Decide' }).click()
  await expect(decide).toHaveCount(0)

  await act(page, 'manufacturing.material_list', list, 'Take into use')
  await expect(page.getByRole('link', { name: 'Make some' })).toBeVisible()
  const order = await create(page, 'manufacturing.order', { itemId: stool, quantity: 2, warehouseId: store })
  await act(page, 'manufacturing.order', order, 'Release')
  await expect(page.getByLabel('Materials in stock')).toContainText('kept for this order')
  await page.goto(`/r/catalogue.item/${wood}`)
  await expect(page.getByRole('main').getByRole('region', { name: 'Stock', exact: true })).toContainText('8 (8 promised)')
  await page.goto(`/r/manufacturing.order/${order}`)
  const materials = page.getByLabel('Materials in stock')
  await materials.getByRole('button', { name: `Take ${names.wood}` }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByLabel('Quantity in pc')).toHaveValue('8')
  await dialog.getByLabel('Quantity in pc').fill('5')
  await dialog.getByRole('button', { name: 'Take from stock' }).click()
  await expect(materials).toContainText('5 of 8 pc')
  await materials.getByRole('button', { name: `Put ${names.wood} back` }).click()
  await dialog.getByLabel('Quantity in pc').fill('5')
  await dialog.getByRole('button', { name: 'Put back' }).click()
  await expect(materials).toContainText('0 of 8 pc')
  await noSidewaysScroll(page)
})

test('a lowest amount becomes a plan to make and buy', async ({ page }) => {
  const { names, wood, stool, store, list } = await workshop(page)
  await act(page, 'manufacturing.material_list', list, 'Take into use')
  await expect(page.getByRole('link', { name: 'Make some' })).toBeVisible()
  await create(page, 'inventory.reorder_rule', { itemId: stool, warehouseId: store, atLeast: 20, fillTo: 20 })
  const contact = await create(page, 'contacts.contact', { kind: 'PERSON', name: unique('Timber'), supplier: true })
  await create(page, 'purchasing.supplier_price', { contactId: contact, itemId: wood, price: 5, days: 3 })
  const plan = await page.request.get(`/api/manufacturing/plan?warehouse=${store}`)
  expect((await plan.json()).rows).toHaveLength(2)

  // The page opens with the first warehouse; choose the new one.
  await page.goto('/manufacturing/planning')
  const name = (await (await page.request.get(`/api/records/inventory.warehouse/${store}`)).json()).record.values.name
  await page.getByLabel('Warehouse').fill(name)
  await page.getByRole('option', { name }).first().click()
  // 20 stools take 80 pieces of wood, and 50 are there.
  await expect(page.getByLabel(`How many ${names.stool}`)).toHaveValue('20')
  await expect(page.getByLabel(`How many ${names.wood}`)).toHaveValue('30')
  await noSidewaysScroll(page)
  await page.screenshot({ path: test.info().outputPath('plan.png'), fullPage: true })
  await page.getByRole('button', { name: 'Create orders for 2 rows' }).click()
  await expect(page.getByText('1 production order planned, 1 draft purchase order made').first()).toBeVisible()
  await expect(page.getByText('Nothing to plan')).toBeVisible()
})

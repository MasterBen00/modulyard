import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('a painter does one step', async ({ page }, info) => {
  await page.goto('/')
  const painter = unique('Paint shop')
  const supplier = await create(page, 'contacts.contact', { name: painter, kind: 'ORGANISATION', supplier: true })
  const { unit, warehouse } = await page.evaluate(async () => {
    const first = async (type: string) => ((await (await fetch(`/api/records/${type}/options?search=`)).json()) as { id: string; name?: string; label?: string }[])[0]!.id
    return { unit: await first('catalogue.unit'), warehouse: await first('inventory.warehouse') }
  })
  const name = unique('Shelf')
  const [board, shelf] = [await create(page, 'catalogue.item', { name: unique('Board'), kind: 'GOODS', unitId: unit, state: 'ACTIVE' }), await create(page, 'catalogue.item', { name, kind: 'GOODS', unitId: unit, state: 'ACTIVE' })]
  const act = (type: string, id: string, action: string) => page.evaluate(async ([url]) => {
    const token = decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '')
    const r = await fetch(url!, { method: 'POST', headers: { 'X-XSRF-TOKEN': token } })
    if (!r.ok) throw new Error(await r.text())
  }, [`/api/records/${type}/${id}/actions/${action}`])
  // The board is used up in a later step that this test never reaches, so no stock is needed.
  const list = await create(page, 'manufacturing.material_list', { itemId: shelf, lines: [{ itemId: board, quantity: 1, step: 2 }], steps: [{ name: 'Paint', supplierId: supplier, price: 3 }, { name: 'Pack' }] })
  await act('manufacturing.material_list', list, 'use')
  const order = await create(page, 'manufacturing.order', { itemId: shelf, quantity: 5, warehouseId: warehouse })
  await act('manufacturing.order', order, 'release')
  await page.goto(`/r/manufacturing.order/${order}`)
  await page.getByRole('button', { name: `Send to ${painter}` }).click()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/outside-send-${info.project.name}.png` })
  await page.getByRole('dialog').getByRole('button', { name: 'Send', exact: true }).click()
  const panel = page.getByRole('region', { name: 'Back from outside' })
  await expect(panel.getByText('5 are still there.')).toBeVisible()
  await panel.getByRole('button', { name: 'Write down what came back' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('Good', { exact: true }).fill('4')
  await dialog.getByLabel('Lost or bad').fill('1')
  await dialog.getByLabel('Note').fill('Scratched')
  await page.screenshot({ path: `test-results/shots/outside-back-${info.project.name}.png` })
  await dialog.getByRole('button', { name: 'Save' }).click()
  await expect(panel.getByText('Everything is back.')).toBeVisible()
  await expect(panel.getByRole('button', { name: 'Enter the bill for 4' })).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/outside-${info.project.name}.png`, fullPage: true })
})

import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('try another line and keep a copy', async ({ page }, info) => {
  await page.goto('/')
  const { unit, warehouse } = await page.evaluate(async () => {
    const first = async (type: string) => ((await (await fetch(`/api/records/${type}/options?search=`)).json()) as { id: string }[])[0]!.id
    return { unit: await first('catalogue.unit'), warehouse: await first('inventory.warehouse') }
  })
  const name = unique('Stool')
  const [board, stool] = [await create(page, 'catalogue.item', { name: unique('Slat'), kind: 'GOODS', unitId: unit, state: 'ACTIVE' }), await create(page, 'catalogue.item', { name, kind: 'GOODS', unitId: unit, state: 'ACTIVE' })]
  const centre = await create(page, 'manufacturing.work_centre', { name: unique('Bench'), dayHours: 8 })
  const list = await create(page, 'manufacturing.material_list', { itemId: stool, lines: [{ itemId: board, quantity: 1 }], steps: [{ name: 'Build', centreId: centre, setupMinutes: 0, runMinutes: 60 }] })
  await page.evaluate(async (id) => {
    const token = decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '')
    const r = await fetch(`/api/records/manufacturing.material_list/${id}/actions/use`, { method: 'POST', headers: { 'X-XSRF-TOKEN': token } })
    if (!r.ok) throw new Error(await r.text())
  }, list)
  await create(page, 'manufacturing.order', { itemId: stool, quantity: 16, warehouseId: warehouse })
  await page.goto('/manufacturing/schedule')
  const line = page.getByRole('region', { name: 'Orders in line' })
  const row = line.getByRole('listitem').filter({ hasText: name })
  const find = page.getByLabel('Find an order')
  await find.fill(name)
  await expect(row).toContainText('Nobody ordered')
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/schedule-one-${info.project.name}.png` })
  await row.getByRole('button', { name: / to the front$/ }).click()
  await expect(page.getByText('You are trying something.')).toBeVisible()
  await page.getByRole('button', { name: 'Try a new order' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('Product').fill(name)
  await page.getByRole('option', { name }).click()
  await dialog.getByRole('button', { name: 'Try it' }).click()
  await expect(line.getByText('New 1')).toBeVisible()
  await find.fill('')
  await line.getByRole('listitem').nth(5).scrollIntoViewIfNeeded()
  await page.screenshot({ path: `test-results/shots/schedule-${info.project.name}.png` })
  await find.fill(name)
  await page.getByRole('button', { name: 'Keep a copy' }).click()
  const copy = unique('Copy')
  await dialog.getByLabel('Name').fill(copy)
  await dialog.getByRole('button', { name: 'Keep' }).click()
  await page.getByRole('button', { name: 'Back to the real one' }).click()
  await expect(line.getByText('New 1')).toBeHidden()
  await page.getByRole('button', { name: copy, exact: true }).click()
  await expect(line.getByText('New 1')).toBeVisible()
  await page.screenshot({ path: `test-results/shots/schedule-try-${info.project.name}.png` })
  await page.getByRole('button', { name: `Delete ${copy}` }).click()
  await expect(page.getByRole('button', { name: copy, exact: true })).toBeHidden()
})

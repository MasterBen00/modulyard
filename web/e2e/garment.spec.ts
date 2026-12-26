import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('sizes, bundles and tickets', async ({ page }, info) => {
  await page.goto('/')
  const send = (url: string) => page.evaluate(async (to) => {
    const token = decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '')
    const r = await fetch(to, { method: 'POST', headers: { 'X-XSRF-TOKEN': token } })
    if (!r.ok) throw new Error(await r.text())
  }, url)
  const { unit, warehouse } = await page.evaluate(async () => {
    const first = async (type: string) => ((await (await fetch(`/api/records/${type}/options?search=`)).json()) as { id: string }[])[0]!.id
    return { unit: await first('catalogue.unit'), warehouse: await first('inventory.warehouse') }
  })
  const polo = await create(page, 'catalogue.item', { name: unique('Polo'), kind: 'GOODS', unitId: unit, state: 'ACTIVE', options: [{ name: 'Colour', choices: ['Red', 'Blue'] }, { name: 'Size', choices: ['S', 'M', 'L'] }] })
  await send(`/api/catalogue/items/${polo}/variants`)
  const cloth = await create(page, 'catalogue.item', { name: unique('Cotton'), kind: 'GOODS', unitId: unit, state: 'ACTIVE' })
  const steps = [{ name: 'Cut', runMinutes: 1 }, { name: 'Sew', runMinutes: 6, pieceRate: 2 }, { name: 'Iron', runMinutes: 2 }]
  const list = await create(page, 'manufacturing.material_list', { itemId: polo, lines: [{ itemId: cloth, quantity: 1, step: 3 }, { itemId: cloth, quantity: 1, step: 3, onlyFor: ['L'] }], steps })
  await send(`/api/records/manufacturing.material_list/${list}/actions/use`)
  await page.goto(`/manufacturing/sizes?item=${polo}`)
  await page.getByLabel('In all').fill('240')
  await page.getByRole('button', { name: "Split like last year's sales" }).click()
  await expect(page.getByLabel('Red M')).toHaveValue('40')
  await page.getByLabel('Red M').fill('80')
  const cutting = page.getByRole('region', { name: 'Cutting' })
  await expect(cutting).toContainText('2 × M')
  await expect(page.getByRole('region', { name: 'The line' })).toContainText('an hour')
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/sizes-${info.project.name}.png`, fullPage: true })

  const goods = await create(page, 'catalogue.item', { name: unique('Cap'), kind: 'GOODS', unitId: unit, state: 'ACTIVE' })
  const caps = await create(page, 'manufacturing.material_list', { itemId: goods, lines: [{ itemId: cloth, quantity: 1, step: 3 }], steps })
  await send(`/api/records/manufacturing.material_list/${caps}/actions/use`)
  const order = await create(page, 'manufacturing.order', { itemId: goods, quantity: 50, warehouseId: warehouse })
  await send(`/api/records/manufacturing.order/${order}/actions/release`)
  await page.goto(`/r/manufacturing.order/${order}`)
  const panel = page.getByRole('region', { name: 'Bundles' })
  await panel.getByRole('button', { name: 'Make bundles' }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Make them' }).click()
  await expect(panel.getByRole('listitem')).toHaveCount(3)
  await panel.getByRole('link', { name: 'Print tickets' }).click()
  await expect(page.getByRole('img', { name: /^QR picture of/ })).toHaveCount(3)
  await page.screenshot({ path: `test-results/shots/tickets-${info.project.name}.png` })
  await page.goBack()
  await panel.getByRole('link', { name: /-001$/ }).click()
  await page.getByLabel('How many went wrong').fill('1')
  await page.getByLabel('Note').fill('Hole')
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/bundle-${info.project.name}.png` })
  await page.getByRole('button', { name: 'Done, 19 good' }).click()
  await expect(page.getByText('Now: Sew')).toBeVisible()
  await page.getByRole('button', { name: 'Done, 19 good' }).click()
  await expect(page.getByText('Now: Iron')).toBeVisible()
})

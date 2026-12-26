import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('one list with rules serves every colour', async ({ page }, info) => {
  await page.goto('/')
  const send = (url: string) => page.evaluate(async (to) => {
    const token = decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '')
    const r = await fetch(to, { method: 'POST', headers: { 'X-XSRF-TOKEN': token } })
    if (!r.ok) throw new Error(await r.text())
  }, url)
  const unit = await page.evaluate(async () => ((await (await fetch('/api/records/catalogue.unit/options?search=')).json()) as { id: string }[])[0]!.id)
  const name = unique('Shirt')
  const options = [{ name: 'Colour', choices: ['Red', 'Blue'] }]
  const shirt = await create(page, 'catalogue.item', { name, kind: 'GOODS', unitId: unit, state: 'ACTIVE', options })
  const cloth = await create(page, 'catalogue.item', { name: unique('Cloth'), kind: 'GOODS', unitId: unit, state: 'ACTIVE', options })
  for (const id of [shirt, cloth]) await send(`/api/catalogue/items/${id}/variants`)
  const list = await create(page, 'manufacturing.material_list', { itemId: shirt, lines: [{ itemId: cloth, quantity: 2, sameVariant: true }], steps: [{ name: 'Sew' }, { name: 'Wash', onlyFor: ['Blue'] }] })
  await page.goto(`/r/manufacturing.material_list/${list}`)
  await expect(page.getByText('This list has rules for variants.')).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/variant-list-${info.project.name}.png`, fullPage: true })
  await page.getByRole('button', { name: 'Take into use' }).click()
  await expect(page.getByText('Make production orders for the variants.')).toBeVisible()
  await page.goto('/r/manufacturing.material_list')
  await page.getByRole('searchbox', { name: 'Search material lists' }).fill(name)
  await expect(page.getByText(`${name}, Red, version 1`).first()).toBeVisible()
})

import { expect, test, type Page } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })
const send = (page: Page, path: string, body: object) => page.evaluate(async ([path, body]) => {
  const answer = await fetch(path, { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') }, body: JSON.stringify(body) })
  if (!answer.ok) throw new Error(await answer.text())
  return JSON.parse((await answer.text()) || '{}')
}, [path, body] as const)

test('two deliveries are fetched in one round', async ({ page }, info) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const act = (type: string, id: string, action: string) => send(page, '/api/records/' + type + '/' + id + '/actions/' + action, {})
  const name = unique('Round house')
  const warehouse = await create(page, 'inventory.warehouse', { name })
  const unit = (await (await page.request.get('/api/records/catalogue.unit/options?search=')).json())[0].id
  const item = await create(page, 'catalogue.item', { name: unique('Round mug'), kind: 'GOODS', state: 'ACTIVE', unitId: unit, cost: 3 })
  const contact = await create(page, 'contacts.contact', { name: unique('Round buyer'), kind: 'ORGANISATION', customer: true, supplier: true })
  const came = await create(page, 'inventory.receipt', { contactId: contact, warehouseId: warehouse, lines: [{ itemId: item, quantity: 9, cost: 3 }] })
  await act('inventory.receipt', came, 'receive')
  for (const quantity of [2, 3]) {
    const id = await create(page, 'inventory.delivery', { contactId: contact, warehouseId: warehouse, lines: [{ itemId: item, quantity }] })
    await act('inventory.delivery', id, 'reserve')
  }
  await page.goto('/inventory/rounds')
  await page.getByLabel('Warehouse', { exact: true }).selectOption({ label: name })
  await page.getByRole('button', { name: 'Suggest a round' }).click()
  await expect(page.getByRole('checkbox').first()).toBeChecked()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/rounds-${info.project.name}.png` })
  await page.getByRole('button', { name: 'Start with 2 deliveries' }).click()
  await expect(page.getByText('0 of 1 fetched')).toBeVisible()
  await expect(page.getByText('Basket 2: 3')).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/round-${info.project.name}.png` })
  await page.getByRole('textbox', { name: /^Taken/ }).fill('4')
  await page.getByRole('button', { name: 'Got it' }).click()
  await expect(page.getByText('Only 4')).toBeVisible()
  await page.getByRole('button', { name: 'Finish the round' }).click()
  await expect(page.getByText(/This round is finished/)).toBeVisible()
})

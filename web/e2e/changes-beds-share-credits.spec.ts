import { expect, test } from '@playwright/test'
import { create, dayAhead, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('a room is let by the bed', async ({ page }, info) => {
  await page.goto('/')
  const house = await create(page, 'property.property', { name: unique('Hostel') })
  const name = unique('Room')
  const room = await create(page, 'property.unit', { name, propertyId: house, kind: 'HOME', rent: 900 })
  await page.goto(`/r/property.unit/${room}`)
  await page.getByRole('button', { name: 'Let it by the bed' }).click()
  await page.getByLabel('How many').fill('3')
  await page.getByLabel('Usual rent of one bed').fill('250')
  await page.getByRole('dialog').getByRole('button', { name: 'Add', exact: true }).click()
  const beds = page.getByLabel('Beds', { exact: true })
  await expect(beds).toContainText('3 of 3 free')
  await expect(beds.getByRole('link', { name: `${name}, bed 3` })).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/beds-${info.project.name}.png` })
})

test('a change of a product shows what it touches', async ({ page }, info) => {
  await page.goto('/')
  const unit = await page.evaluate(async () => (await (await fetch('/api/records/catalogue.unit/find', { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') }, body: '{}' })).json()).rows[0].id as string)
  const goods = (what: string) => create(page, 'catalogue.item', { name: unique(what), kind: 'GOODS', state: 'ACTIVE', unitId: unit, cost: 3 })
  const [lid, steel] = [await goods('Lid'), await goods('Steel')]
  const list = await create(page, 'manufacturing.material_list', { itemId: lid, lines: [{ itemId: steel, quantity: 2 }] })
  await page.goto(`/r/manufacturing.material_list/${list}`)
  await page.getByRole('button', { name: 'Take into use' }).click()
  await page.getByRole('button', { name: 'Make a new version' }).click()
  await page.getByRole('link', { name: 'Ask for this change' }).click()
  await page.getByLabel('What changes').fill(unique('Thinner lid'))
  await page.getByLabel('Reason').selectOption('COST')
  await page.getByLabel('Why, and what was tested').fill('It is strong enough')
  await page.getByRole('button', { name: /^(Save|Create)/ }).first().click()
  await expect(page.getByLabel('What it touches')).toContainText('version 1 to 2')
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/change-${info.project.name}.png`, fullPage: true })
})

test('short stock is shared out', async ({ page }, info) => {
  await page.goto('/')
  const found = await page.evaluate(async () => {
    const headers = { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') }
    const first = async (type: string) => (await (await fetch(`/api/records/${type}/find`, { method: 'POST', headers, body: '{}' })).json()).rows[0].id as string
    return { unit: await first('catalogue.unit'), warehouse: await first('inventory.warehouse') }
  })
  const item = await create(page, 'catalogue.item', { name: unique('Rice'), kind: 'GOODS', state: 'ACTIVE', unitId: found.unit })
  for (const who of ['Anna', 'Ben']) {
    const contact = await create(page, 'contacts.contact', { name: unique(who), kind: 'PERSON', customer: true })
    await create(page, 'inventory.delivery', { contactId: contact, warehouseId: found.warehouse, lines: [{ itemId: item, quantity: 4 }] })
  }
  await page.goto(`/r/catalogue.item/${item}`)
  await page.getByRole('link', { name: 'Share out' }).click()
  await expect(page.getByRole('main').getByText('to share in')).toBeVisible()
  await page.getByLabel(/^For Anna/).fill('1')
  await expect(page.getByText('1 too many')).toBeVisible()
  await page.getByRole('button', { name: 'Same share for all' }).click()
  await page.getByRole('button', { name: 'Save' }).click()
  await expect(page.getByText('Shared out', { exact: true })).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/share-${info.project.name}.png` })
})

test('prepaid credits are sold for usage', async ({ page }) => {
  await page.goto('/')
  const plan = await create(page, 'subscriptions.plan', { name: unique('Cloud'), kind: 'PLAN', every: 1, unit: 'MONTH' })
  await create(page, 'subscriptions.price', { planId: plan, kind: 'USAGE', unit: 'GB', unitPrice: 2, startsOn: dayAhead(0) })
  const contact = await create(page, 'contacts.contact', { name: unique('Cora'), kind: 'PERSON', customer: true })
  const sub = await create(page, 'subscriptions.subscription', { contactId: contact, planId: plan, startsOn: dayAhead(0) })
  await page.goto(`/r/subscriptions.subscription/${sub}`)
  await page.getByRole('button', { name: 'Start', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Start', exact: true }).click()
  await page.getByRole('link', { name: 'Sell prepaid credits' }).click()
  await page.getByLabel('How many').fill('100')
  await page.getByLabel('Price for all of them, before tax').fill('150')
  await page.getByRole('button', { name: /^(Save|Create)/ }).first().click()
  await page.getByRole('button', { name: 'Sell', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Sell', exact: true }).click()
  await expect(page.getByRole('main').getByText('Can be used').first()).toBeVisible()
  await page.goto(`/r/subscriptions.subscription/${sub}`)
  await expect(page.getByLabel('Usage', { exact: true })).toContainText('100 prepaid left')
  await noSidewaysScroll(page)
})

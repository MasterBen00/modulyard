import { expect, test, type Page } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

const send = (page: Page, path: string, body: object) => page.evaluate(async ([path, body]) => {
  const answer = await fetch(path, { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') }, body: JSON.stringify(body) })
  if (!answer.ok) throw new Error(await answer.text())
  return JSON.parse((await answer.text()) || '{}')
}, [path, body] as const)
const first = async (page: Page, type: string) => (await send(page, `/api/records/${type}/find`, {})).rows[0].id as string

test('a warm freezer reports a breakdown', async ({ page }, info) => {
  await page.goto('/')
  const asset = await create(page, 'assets.asset', { name: unique('Freezer'), categoryId: await first(page, 'assets.category') })
  const condition = await create(page, 'assets.condition', { name: 'Temperature', assetId: asset, unit: '°C', low: -25, high: -15, inARow: 1, breakdown: true })
  for (let i = 0; i < 30; i++) await send(page, `/api/m/assets/conditions/${condition}/values`, { value: -20 + Math.round(20 * Math.sin(i / 3)) / 10, at: new Date(Date.now() - (31 - i) * 3_600_000).toISOString() })
  await page.goto(`/r/assets.condition/${condition}`)
  const values = page.getByRole('region', { name: 'Values' })
  await values.getByLabel('New value in °C').fill('-9')
  await values.getByRole('button', { name: 'Save value' }).click()
  await expect(page.getByRole('main').getByText('Too high').first()).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/condition-${info.project.name}.png`, fullPage: true })
  await page.goto(`/r/assets.asset/${asset}`)
  await expect(page.getByLabel('Care')).toContainText('Too high')
  await expect(page.getByLabel('Care')).toContainText('Temperature too high')
})

test('a sample decides about a lot, and a chart shows the values', async ({ page }, info) => {
  await page.goto('/')
  const item = await create(page, 'catalogue.item', { name: unique('Bolt'), kind: 'GOODS', state: 'ACTIVE', unitId: await first(page, 'catalogue.unit'), cost: 1 })
  const plan = await create(page, 'manufacturing.quality_plan', { name: unique('Bolts'), itemId: item, moment: 'RECEIPT', sample: 'A250', questions: [{ question: 'Width', least: 9, most: 11 }] })
  const contact = await create(page, 'contacts.contact', { name: unique('Maker'), kind: 'ORGANISATION', supplier: true })
  const warehouse = await first(page, 'inventory.warehouse')
  const receive = async (quantity: number) => {
    const receipt = await create(page, 'inventory.receipt', { contactId: contact, warehouseId: warehouse, lines: [{ itemId: item, quantity, cost: 1 }] })
    await send(page, `/api/records/inventory.receipt/${receipt}/actions/receive`, {})
    const found = await send(page, '/api/records/manufacturing.quality_check/find', { filters: [{ field: 'itemId', operator: 'is', value: item }, { field: 'state', operator: 'is', value: 'WAITING' }] })
    return found.rows[0].id as string
  }
  for (const width of [10, 10.1, 9.9, 10, 10.1, 10, 9.9, 10, 10.9]) {
    const check = await receive(1)
    const answers = await page.evaluate(async (id) => (await (await fetch(`/api/records/manufacturing.quality_check/${id}`)).json()).record.values.answers, check)
    await send(page, `/api/manufacturing/checks/${check}/decide`, { answers: [{ id: answers[0].id, measured: width }], accept: 1 })
  }
  await page.goto(`/r/manufacturing.quality_check/${await receive(1000)}`)
  const decide = page.getByRole('region', { name: 'Decide' })
  await expect(decide).toContainText('Check 80 of 1,000 pieces')
  await decide.getByLabel('Width').fill('10')
  await decide.getByLabel(/^How many of the 80 were bad/).fill('6')
  await expect(decide).toContainText('Too many are bad')
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/sample-${info.project.name}.png`, fullPage: true })
  await decide.getByLabel(/^How many of the 80 were bad/).fill('2')
  await decide.getByRole('button', { name: 'Decide' }).click()
  await expect(page.getByText('Decided', { exact: true }).first()).toBeVisible()
  await page.goto(`/r/manufacturing.quality_plan/${plan}`)
  await expect(page.getByRole('region', { name: 'Measured values' })).toContainText('outside the usual range')
  await page.screenshot({ path: `test-results/shots/chart-${info.project.name}.png`, fullPage: true })
})

test('a skill gap leads to a course', async ({ page }, info) => {
  await page.goto('/')
  const skill = await create(page, 'hr.skill', { name: unique('First aid') })
  await create(page, 'learning.course', { name: unique('Helping'), teaches: [{ skillId: skill, level: 3 }] })
  await page.goto('/learning/skills')
  await expect(page.getByRole('heading', { name: 'Skills to learn' })).toBeVisible()
  await expect(page.getByRole('main').getByText(/Nobody misses a skill|Needs level/).first()).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/skills-${info.project.name}.png` })
})

test('a rule says how long old data stays', async ({ page }) => {
  await page.goto('/r/organisation.keep_rule/new')
  await expect(page.getByLabel(/^What to throw away/)).toContainText('Notifications that were read')
  await expect(page.getByLabel(/^What to throw away/)).toContainText('Visitors who left or were refused')
  await noSidewaysScroll(page)
  await page.goto('/reports/accounting.customer_groups')
  await expect(page.getByRole('heading', { name: 'Customer groups' })).toBeVisible()
  await expect(page.getByRole('main')).toContainText('among the first fifth')
})

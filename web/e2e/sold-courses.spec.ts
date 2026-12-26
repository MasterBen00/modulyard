import { expect, test, type Page } from '@playwright/test'
import { create, emailedLink, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

const ask = (page: Page, method: string, path: string, body?: object) => page.evaluate(async ([method, path, body]) => {
  const answer = await fetch(path, { method, headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') }, body: body ? JSON.stringify(body) : undefined })
  const text = await answer.text()
  if (!answer.ok) throw new Error(`${path}: ${text}`)
  return text ? JSON.parse(text) : null
}, [method, path, body] as const)
const first = async (page: Page, type: string, field: string, value: string) => (await ask(page, 'POST', `/api/records/${type}/find`, { filters: [{ field, operator: 'is', value }] })).rows[0].id as string

test('a business buys two places, and says who takes them', async ({ page, browser }, info) => {
  test.setTimeout(120_000)
  await page.goto('/')
  const name = unique('Forklift')
  const course = await create(page, 'learning.course', { name })
  const { saved } = await ask(page, 'PUT', `/api/m/learning/courses/${course}`, { saved: 1, content: { inOrder: false, certificate: false, sections: [{ key: crypto.randomUUID(), title: 'All of it', lessons: [{ key: crypto.randomUUID(), kind: 'PAGE', title: 'Start', required: true, blocks: [{ type: 'TEXT', text: 'Look around first.' }] }] }] } })
  await ask(page, 'POST', `/api/m/learning/courses/${course}/publish`, { saved })
  const unitId = (await ask(page, 'POST', '/api/records/catalogue.unit/find', {})).rows[0].id
  const itemId = await create(page, 'catalogue.item', { name, kind: 'SERVICE', unitId, state: 'ACTIVE' })
  const offer = await create(page, 'learning.offer', { name, itemId, days: 90, active: true, courses: [{ courseId: course }] })
  const email = `${name.toLowerCase().replaceAll(' ', '-')}@example.test`
  const contactId = await create(page, 'contacts.contact', { name: `${name} Ltd`, kind: 'ORGANISATION', customer: true, email })
  const invoice = await create(page, 'accounting.invoice', { contactId, lines: [{ itemId, description: name, quantity: 2, price: 100, accountId: await first(page, 'accounting.account', 'code', '4000') }] })
  await ask(page, 'POST', `/api/records/accounting.invoice/${invoice}/actions/post`)
  const { balance } = (await ask(page, 'GET', `/api/records/accounting.invoice/${invoice}`)).record.values
  const receipt = await create(page, 'accounting.receipt', { contactId, accountId: await first(page, 'accounting.account', 'code', '1020'), amount: balance, lines: [{ documentId: invoice, amount: balance }] })
  await ask(page, 'POST', `/api/records/accounting.receipt/${receipt}/actions/post`)

  const context = await browser.newContext({ storageState: { cookies: [], origins: [] }, viewport: page.viewportSize() })
  const buyer = await context.newPage()
  await buyer.goto(await emailedLink(email))
  await expect(buyer.getByRole('heading', { name })).toBeVisible()
  await buyer.getByRole('button', { name: 'Give this place' }).click()
  await expect(buyer.getByText('Enter the name.')).toBeVisible()
  const learner = `learner-${Math.random().toString(36).slice(2, 9)}@example.test`
  await buyer.getByLabel('Name').fill('Kim Learner')
  await buyer.getByLabel('Email').fill(learner)
  await buyer.getByRole('button', { name: 'Give this place' }).click()
  await expect(buyer.getByRole('status')).toContainText('Kim Learner gets an email')
  await expect(buyer.getByRole('region', { name: 'Places given' })).toContainText('Kim Learner')
  await noSidewaysScroll(buyer)
  await buyer.screenshot({ path: `test-results/shots/places-${info.project.name}.png`, fullPage: true })
  await buyer.goto(await emailedLink(learner))
  await expect(buyer.getByRole('heading', { name })).toBeVisible()
  await context.close()

  await page.goto(`/r/learning.offer/${offer}`)
  await expect(page.getByRole('heading', { name })).toBeVisible()
  await page.screenshot({ path: `test-results/shots/offer-${info.project.name}.png`, fullPage: true })
})

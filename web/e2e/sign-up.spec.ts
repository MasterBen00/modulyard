import { expect, test, type Page } from '@playwright/test'
import { create, emailedLink, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

const ask = (page: Page, method: string, path: string, body?: object) => page.evaluate(async ([method, path, body]) => {
  const answer = await fetch(path, { method, headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') }, body: body ? JSON.stringify(body) : undefined })
  const text = await answer.text()
  if (!answer.ok) throw new Error(`${path}: ${text}`)
  return text ? JSON.parse(text) : null
}, [method, path, body] as const)

test('somebody new chooses a plan and starts it from their email', async ({ page, browser }, info) => {
  test.setTimeout(90_000)
  await page.goto('/subscriptions/settings')
  const box = page.getByLabel('New customers can start by themselves')
  await box.check()
  const address = await page.getByRole('link', { name: /open\/subscribe/ }).getAttribute('href')
  await page.getByRole('button', { name: 'Save', exact: true }).first().click()
  await expect(page.getByText('Saved', { exact: true })).toBeVisible()
  const name = unique('Tea club')
  const plan = await create(page, 'subscriptions.plan', { name, kind: 'PLAN', every: 1, unit: 'MONTH', online: true, about: 'Two new teas each month.' })
  await create(page, 'subscriptions.price', { planId: plan, kind: 'FIXED', startsOn: '2020-01-01', basePrice: 300 })

  const context = await browser.newContext({ storageState: { cookies: [], origins: [] }, viewport: page.viewportSize() })
  const visitor = await context.newPage()
  await visitor.goto(`${address}?plan=${plan}`)
  await expect(visitor.getByRole('radio', { name: new RegExp(name) })).toBeChecked()
  await visitor.getByRole('button', { name: 'Go on' }).click()
  await expect(visitor.getByText('Enter your name.')).toBeVisible()
  const email = `tea-${Math.random().toString(36).slice(2, 9)}@example.test`
  await visitor.getByLabel('Your name').fill('Robin Tea')
  await visitor.getByLabel('Email').fill(email)
  await noSidewaysScroll(visitor)
  await visitor.screenshot({ path: `test-results/shots/subscribe-${info.project.name}.png` })
  await visitor.getByRole('button', { name: 'Go on' }).click()
  await expect(visitor.getByRole('heading', { name: 'Look in your mailbox' })).toBeVisible()
  await visitor.goto(await emailedLink(email))
  await expect(visitor.getByRole('heading', { name })).toBeVisible()
  await visitor.screenshot({ path: `test-results/shots/subscribe-confirm-${info.project.name}.png` })
  await visitor.getByRole('button', { name: 'Start and get the invoice' }).click()
  await expect(visitor).toHaveURL(/open\/subscriptions\//)
  await expect(visitor.getByRole('heading', { name }).first()).toBeVisible()
  await context.close()
})

test('a page of the website shows the plans', async ({ page }, info) => {
  await page.goto('/')
  const settings = '/api/m/subscriptions/settings'
  const { values } = await ask(page, 'GET', settings)
  await ask(page, 'PUT', settings, { ...values, signUp: true })
  // Only a few are shown, and an earlier run may have left its own.
  const { rows } = await ask(page, 'POST', '/api/records/subscriptions.plan/find', { size: 200, filters: [{ field: 'name', operator: 'contains', value: 'Coffee club' }] })
  for (const old of rows as { id: string; values: { online: boolean } }[]) if (old.values.online) await ask(page, 'POST', `/api/records/subscriptions.plan/${old.id}/archive`, {})
  const name = unique('Coffee club')
  const plan = await create(page, 'subscriptions.plan', { name, kind: 'PLAN', every: 1, unit: 'MONTH', online: true })
  await create(page, 'subscriptions.price', { planId: plan, kind: 'FIXED', startsOn: '2020-01-01', basePrice: 300 })
  const title = unique('Clubs')
  const id = await create(page, 'website.page', { title, address: title.toLowerCase().replace(' ', '-') })
  const block = { kind: 'OFFERS', title: 'Join a club', text: null, picture: null, about: null, button: null, to: null, look: 'PLANS', category: null, most: 3, items: [] }
  const { html } = await ask(page, 'POST', `/api/website/pages/${id}/preview`, { title, blocks: [block] })
  expect(html).toContain('/open/subscribe/')
  const { record } = await ask(page, 'GET', `/api/records/website.page/${id}`)
  await ask(page, 'PUT', `/api/website/pages/${id}`, { version: record.version, blocks: [block] })
  await page.goto(`/website/pages/${id}`)
  await expect(page.getByText('Plans, bookings or rentals').first()).toBeVisible()
  await page.setContent(html)
  await expect(page.getByRole('link', { name: `Choose ${name}` })).toHaveAttribute('href', new RegExp(`[?&]plan=${plan}(?:&|$)`))
  await page.screenshot({ path: `test-results/shots/offers-${info.project.name}.png` })
})

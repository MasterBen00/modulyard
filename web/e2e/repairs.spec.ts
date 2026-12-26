import { expect, test, type Page } from '@playwright/test'
import { SIGNED_IN, create, noSidewaysScroll, unique } from './help'

test.use({ storageState: SIGNED_IN })

const shot = (page: Page, name: string) => page.screenshot({ path: `test-results/shots/${name}-${page.viewportSize()!.width}.png`, fullPage: true })

test('a repair goes from the desk back to the customer', async ({ page }) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const who = await create(page, 'contacts.contact', { name: unique('Owner of a lamp'), kind: 'PERSON' })
  const product = unique('Lamp')
  const id = await create(page, 'helpdesk.repair', { product, contactId: who, receivedOn: '2026-03-01', boughtOn: '2026-01-01', warrantyMonths: 12, decision: 'DATE', problem: 'No light', lines: [{ kind: 'PART', text: 'Socket', quantity: 1, price: 12 }] })
  await page.goto(`/r/helpdesk.repair/${id}`)
  for (const [step, state] of [['Customer agrees', 'Being repaired'], ['It is ready', 'Ready'], ['Given back', 'Given back']]) {
    await page.getByRole('button', { name: step!, exact: true }).click()
    const sure = page.getByRole('dialog').getByRole('button', { name: step!, exact: true })
    if (step !== 'Customer agrees') await sure.click()
    await expect(page.getByRole('main').getByText(state!, { exact: true }).first()).toBeVisible()
  }
  await expect(page.getByText('This repair is over.')).toBeVisible()
  await noSidewaysScroll(page)
  await shot(page, 'repair')
  await page.goto('/reports/helpdesk.repairs?from=2026-01-01&to=2026-12-31')
  await expect(page.getByText(product)).toBeVisible()
})

test('brand files, commission of agents and the new reports open', async ({ page }) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const colour = await create(page, 'marketing.brand_asset', { name: unique('Blue'), kind: 'COLOUR', value: '#0a66ff' })
  await page.goto(`/r/marketing.brand_asset/${colour}`)
  await expect(page.getByRole('heading', { name: 'Blue' })).toBeVisible()
  await noSidewaysScroll(page)
  await shot(page, 'brand')
  await page.goto('/r/property.agent_fee')
  await expect(page.getByRole('heading', { name: "Agents' commission", exact: true })).toBeVisible()
  for (const [key, title] of [['learning.later', 'Did the course help'], ['learning.team', 'Courses of my team'], ['crm.targets', '']]) {
    await page.goto(`/reports/${key}`)
    if (title) await expect(page.getByRole('heading', { name: title, exact: true })).toBeVisible()
    await expect(page.getByRole('table')).toBeVisible()
    await expect(page.getByRole('alert')).toHaveCount(0)
  }
})

test('an earlier version of a page comes back, and driver pay and claims open', async ({ page }) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const send = (path: string, method: string, body?: object) => page.evaluate(async ([path, method, body]) => {
    const answer = await fetch(path as string, { method: method as string, headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') }, body: body ? JSON.stringify(body) : undefined })
    const text = await answer.text()
    if (!answer.ok) throw new Error(`${path as string}: ${text}`)
    return text ? JSON.parse(text) : null
  }, [path, method, body] as const)
  const title = unique('Versions')
  const id = await create(page, 'website.page', { title })
  for (const text of ['First words', 'Second words']) {
    const { page: now } = await send(`/api/website/pages/${id}`, 'GET')
    await send(`/api/website/pages/${id}`, 'PUT', { version: now.version, blocks: [{ kind: 'TEXT', title: 'Hello', text }] })
    await send(`/api/records/website.page/${id}/actions/publish`, 'POST')
  }
  await page.goto(`/r/website.page/${id}`)
  await page.getByText('Earlier versions (2)').click()
  await expect(page.getByText('Online now', { exact: true })).toBeVisible()
  await noSidewaysScroll(page)
  await shot(page, 'versions')
  await page.getByRole('button', { name: /^Bring back/ }).first().click()
  await expect(page.getByText('Brought back as a draft. Publish it to put it online.', { exact: true })).toBeVisible()
  expect(JSON.stringify(await send(`/api/website/pages/${id}`, 'GET'))).toContain('First words')
  await send(`/api/records/website.page/${id}/actions/offline`, 'POST')
  for (const [key, title] of [['delivery.pay', 'Pay of drivers'], ['delivery.claims', 'Damage claims']]) {
    await page.goto(`/reports/${key}`)
    await expect(page.getByRole('heading', { name: title!, exact: true })).toBeVisible()
    await expect(page.getByRole('table')).toBeVisible()
  }
})

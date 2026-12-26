import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('a box goes out and the customer moves the next one', async ({ page, browser }, info) => {
  await page.goto('/')
  const send = (url: string, body?: object) => page.evaluate(async ([to, what]) => {
    const token = decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '')
    const r = await fetch(to as string, { method: 'POST', headers: { 'X-XSRF-TOKEN': token, 'Content-Type': 'application/json' }, body: what ? JSON.stringify(what) : undefined })
    if (!r.ok) throw new Error(await r.text())
    return r.text()
  }, [url, body] as const)
  const unit = await page.evaluate(async () => ((await (await fetch('/api/records/catalogue.unit/options?search=')).json()) as { id: string }[])[0]!.id)
  const beans = await create(page, 'catalogue.item', { name: unique('Beans'), kind: 'GOODS', unitId: unit, state: 'ACTIVE' })
  const plan = await create(page, 'subscriptions.plan', { name: unique('Coffee club'), kind: 'PLAN', every: 1, unit: 'MONTH', boxEvery: 2, boxUnit: 'WEEK', goods: [{ itemId: beans, quantity: 2 }] })
  await create(page, 'subscriptions.price', { planId: plan, kind: 'FIXED', basePrice: 30, startsOn: '2020-01-01' })
  const customer = await create(page, 'contacts.contact', { name: unique('Drinker'), kind: 'PERSON', customer: true })
  const day = await page.evaluate(() => new Date().toLocaleDateString('en-CA'))
  const id = await create(page, 'subscriptions.subscription', { planId: plan, contactId: customer, startsOn: day })
  await send(`/api/records/subscriptions.subscription/${id}/actions/start`)
  await page.goto(`/r/subscriptions.subscription/${id}`)
  const panel = page.getByRole('region', { name: 'Boxes' })
  await panel.getByRole('button', { name: 'Send one now' }).click()
  await expect(panel.getByRole('link', { name: 'Box 1' })).toBeVisible()
  await panel.scrollIntoViewIfNeeded()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/box-panel-${info.project.name}.png` })

  const { url } = JSON.parse(await send(`/api/m/subscriptions/${id}/link`)) as { url: string }
  const other = await browser.newContext({ ...info.project.use, storageState: undefined })
  const guest = await other.newPage()
  await guest.goto(new URL(url).pathname)
  const mine = guest.getByRole('region', { name: 'Your boxes' })
  await expect(mine).toContainText('Beans')
  await mine.getByRole('button', { name: 'Another address' }).click()
  await mine.getByLabel('Send my boxes to').fill('12 Lake Road')
  await mine.getByRole('button', { name: 'Save' }).click()
  await expect(mine.getByText('To: 12 Lake Road')).toBeVisible()
  await noSidewaysScroll(guest)
  await guest.screenshot({ path: `test-results/shots/box-guest-${info.project.name}.png`, fullPage: true })
  await other.close()
})

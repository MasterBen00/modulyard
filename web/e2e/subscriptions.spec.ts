import { expect, test, type Page } from '@playwright/test'
import { dayAhead, change, create, emailedLink, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })
const inDays = (days: number) => dayAhead(days)

// Customers see only the first plans, so ours do not stay on offer.
const made: string[] = []
test.afterEach(async ({ page }) => { for (const id of made.splice(0)) await change(page, 'subscriptions.plan', id, { online: false }) })

/** A small and a big plan that customers may choose, and a customer with an email address. */
async function prepare(page: Page) {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const [small, big, customer] = [unique('Small'), unique('Big'), unique('Reader')]
  const plan = (name: string) => create(page, 'subscriptions.plan', { name, kind: 'PLAN', every: 1, unit: 'MONTH', online: true })
  const smallId = await plan(small)
  const bigId = await plan(big)
  made.push(smallId, bigId)
  await create(page, 'subscriptions.price', { planId: smallId, kind: 'PERSON', unitPrice: '10', startsOn: inDays(-60) })
  await create(page, 'subscriptions.price', { planId: bigId, kind: 'PERSON', unitPrice: '25', startsOn: inDays(-60) })
  const email = `${customer.toLowerCase().replace(' ', '.')}@people.example`
  const contact = await create(page, 'contacts.contact', { name: customer, kind: 'PERSON', customer: true, email })
  const subscription = (more: object = {}) => create(page, 'subscriptions.subscription', { contactId: contact, planId: smallId, people: 2, startsOn: inDays(0), ...more })
  return { small, big, smallId, bigId, customer, email, subscription }
}
async function start(page: Page, id: string) {
  await page.goto(`/r/subscriptions.subscription/${id}`)
  await page.getByRole('button', { name: 'Start', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Start', exact: true }).click()
  await expect(page.getByRole('region', { name: 'Change this subscription' })).toBeVisible()
}

test('staff start, change and cancel a subscription and see every amount first', async ({ page }) => {
  const { big, subscription } = await prepare(page)
  const id = await subscription()
  await page.goto(`/r/subscriptions.subscription/${id}`)
  await expect(page.getByRole('region', { name: 'First bill' }).or(page.getByRole('region', { name: 'Next bill' }))).toContainText('20.00')
  await start(page, id)
  const bills = page.getByRole('region', { name: 'Bills', exact: true })
  await expect(bills).toContainText('20.00')
  await bills.getByRole('button').first().click()
  await expect(bills.getByText('Invoice', { exact: false }).first()).toBeVisible()
  await noSidewaysScroll(page)

  const dialog = page.getByRole('dialog')
  await page.getByRole('button', { name: 'Change', exact: true }).click()
  await dialog.getByRole('combobox', { name: 'Plan' }).fill(big)
  await page.getByRole('option', { name: big }).click()
  // The whole period is still ahead: 50 for the new plan, 20 back for the old one.
  await expect(dialog.getByRole('region', { name: 'What is billed now' })).toContainText('30.00')
  await noSidewaysScroll(page)
  await dialog.getByRole('button', { name: 'Change now' }).click()
  await expect(dialog).toBeHidden()
  await expect(bills).toContainText('30.00')
  await expect(page.getByRole('region', { name: 'Next bill' })).toContainText('50.00')

  await page.getByRole('button', { name: 'Cancel', exact: true }).click()
  await dialog.getByRole('radio', { name: /^Now/ }).check()
  await expect(dialog.getByRole('region', { name: 'What is billed now' })).toContainText('Given back')
  await dialog.getByRole('radio', { name: /^After/ }).check()
  await dialog.getByRole('button', { name: 'Cancel subscription' }).click()
  await expect(dialog).toBeHidden()
  await expect(page.getByText(/It ends after/)).toBeVisible()
  await page.getByRole('button', { name: 'Keep going' }).click()
  await expect(page.getByText(/It ends after/)).toBeHidden()
})

test('a customer changes, pauses, cancels and keeps the plan with the emailed link', async ({ page, browser }) => {
  const { big, email, subscription } = await prepare(page)
  await start(page, await subscription())
  await page.getByRole('region', { name: 'Private page' }).getByRole('button', { name: 'Email it' }).click()
  await expect(page.getByText('Sent', { exact: true }).first()).toBeVisible()
  const visitor = await browser.newContext({ storageState: { cookies: [], origins: [] }, viewport: page.viewportSize()! })
  const mine = await visitor.newPage()
  await mine.goto(new URL(await emailedLink(email)).pathname)
  await expect(mine.getByText('Running')).toBeVisible()
  await noSidewaysScroll(mine)

  const dialog = mine.getByRole('dialog')
  await mine.getByRole('button', { name: 'Change plan' }).click()
  await dialog.getByRole('radio', { name: new RegExp(big) }).check()
  await expect(dialog.getByRole('region', { name: 'What you pay now' })).toContainText('30.00')
  await noSidewaysScroll(mine)
  await dialog.getByRole('button', { name: 'Change plan' }).click()
  await expect(mine.getByRole('status')).toContainText('Your plan is changed.')
  await expect(mine.getByRole('heading', { level: 1 })).toHaveText(big)
  await expect(mine.getByRole('region', { name: 'Invoices' })).toContainText('30.00')

  await mine.getByRole('button', { name: 'Pause' }).click()
  await dialog.getByRole('button', { name: 'Pause' }).click()
  await expect(mine.getByText(/and then it pauses/)).toBeVisible()
  await mine.getByRole('button', { name: 'Keep my subscription' }).click()
  await expect(mine.getByText(/It renews on/)).toBeVisible()

  await mine.getByRole('button', { name: 'Cancel subscription' }).click()
  await dialog.getByRole('button', { name: 'Yes, cancel it' }).click()
  await expect(mine.getByText(/and then it ends/)).toBeVisible()
  await expect(mine.getByRole('button', { name: 'Cancel subscription' })).toBeHidden()
  await mine.goto('/open/subscriptions/not-a-real-link')
  await expect(mine.getByRole('heading', { name: 'This link does not work' })).toBeVisible()
  await visitor.close()
})

test('a new price version is for new customers, and chosen ones are moved', async ({ page }) => {
  const { smallId, customer, subscription } = await prepare(page)
  await start(page, await subscription())
  await page.goto(`/r/subscriptions.plan/${smallId}`)
  const versions = page.getByRole('region', { name: 'Price versions' })
  await expect(versions).toContainText('10.00 for each person')
  await versions.getByRole('link', { name: 'New price version' }).click()
  await page.getByLabel('Price for one person or unit').fill('12')
  await page.getByRole('button', { name: 'Save' }).click()
  await page.getByRole('button', { name: 'Choose customers' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('checkbox', { name: new RegExp(customer) }).check()
  await expect(dialog).toContainText('24.00')
  await noSidewaysScroll(page)
  await dialog.getByRole('button', { name: 'Move 1 customer' }).click()
  await expect(dialog).toBeHidden()
  await page.goto(`/r/subscriptions.plan/${smallId}`)
  await expect(versions).toContainText('Version 2')
})

test('the test clock shows later bills and makes no invoice', async ({ page }) => {
  const { subscription } = await prepare(page)
  await start(page, await subscription({ test: true }))
  const clock = page.getByRole('region', { name: 'Test clock' })
  await clock.getByLabel('Go to').fill(inDays(65))
  await clock.getByRole('button', { name: 'Go' }).click()
  const bills = page.getByRole('region', { name: 'Bills', exact: true })
  await expect(bills.getByRole('listitem').filter({ hasText: ' to ' })).toHaveCount(3)
  await expect(bills).toContainText('test')
  await noSidewaysScroll(page)
})

test('settings are kept and checked', async ({ page }) => {
  await page.goto('/subscriptions/settings')
  const days = page.getByLabel('Try again or remind, days after the invoice is due')
  const before = await days.inputValue()
  await days.fill('5, x')
  await page.getByRole('button', { name: 'Save' }).click()
  await expect(days).toHaveAttribute('aria-invalid', 'true')
  await noSidewaysScroll(page)
  await days.fill(before)
  await page.getByRole('button', { name: 'Save' }).click()
  await expect(page.getByText('Saved', { exact: true }).first()).toBeVisible()
})

import { expect, test } from '@playwright/test'
import { create, emailedLink, kitRequest, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('a customer pays an invoice from an email, and it shows in the books', async ({ page, browser, isMobile }) => {
  // One connection of a kind per company, so two of these at once would disturb each other. Phone width is checked below.
  test.skip(isMobile)
  test.setTimeout(90_000)
  await page.goto('/')
  const { connections } = await kitRequest<{ connections: { connector: string }[] }>(page, '/api/connections')
  if (!connections.some((c) => c.connector === 'fake-payment')) await kitRequest(page, '/api/connections', 'POST', { connector: 'fake-payment', settings: { account: 'a', key: 'k' } })

  await page.goto('/accounting/settings')
  await expect(page.getByLabel(/Customers may pay invoices online/)).toBeChecked()
  await expect(page.getByLabel('Payouts arrive in')).toBeVisible()
  await noSidewaysScroll(page)

  const pay = async (start: string) => {
    const email = `${start}-${unique('x').replace(' ', '')}@example.test`
    const customer = await create(page, 'contacts.contact', { name: unique('Online customer'), kind: 'ORGANISATION', customer: true, email })
    const invoice = await create(page, 'accounting.invoice', { contactId: customer, lines: [{ description: 'Website', price: 120 }] })
    await page.goto(`/r/accounting.invoice/${invoice}`)
    await page.getByRole('button', { name: 'Post', exact: true }).click()
    await page.getByRole('dialog').getByRole('button', { name: 'Post' }).click()
    await expect(page.getByRole('heading', { level: 1 })).toContainText(/INV-/)
    await page.getByRole('button', { name: 'Send by email' }).click()
    const dialog = page.getByRole('dialog')
    if (await dialog.isVisible()) await dialog.getByRole('button', { name: 'Send by email' }).click()
    const outside = await browser.newPage({ storageState: { cookies: [], origins: [] }, viewport: { width: 375, height: 812 } })
    await outside.goto(await emailedLink(email))
    await noSidewaysScroll(outside)
    await outside.getByRole('button', { name: /^Pay / }).click()
    return { invoice, outside }
  }

  const good = await pay('good')
  await expect(good.outside.getByText('Thank you. We received your payment.')).toBeVisible()
  await expect(good.outside.getByRole('button', { name: /^Pay / })).toHaveCount(0)
  await noSidewaysScroll(good.outside)
  await good.outside.close()
  await page.goto(`/r/accounting.invoice/${good.invoice}`)
  await expect(page.getByText('Nothing is left open.')).toBeVisible()
  await page.goto('/r/accounting.online_payment')
  await expect(page.getByRole('main').getByText('Paid', { exact: true }).first()).toBeVisible()

  const stopped = await pay('nopay')
  await expect(stopped.outside.getByText('The payment was not finished, so nothing was taken.')).toBeVisible()
  await expect(stopped.outside.getByRole('button', { name: /^Pay / })).toBeVisible()
  await stopped.outside.close()
})

test('notifications on this device say what is missing or can be switched on', async ({ page }) => {
  await page.goto('/settings/account')
  const panel = page.getByRole('region', { name: 'Notifications on this device' })
  await expect(panel.getByRole('button', { name: 'Switch on for this device' }).or(panel.getByText(/blocked|cannot show|https/))).toBeVisible()
  await noSidewaysScroll(page)
})

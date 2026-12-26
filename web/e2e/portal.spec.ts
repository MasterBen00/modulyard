import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('a customer signs in to the portal, looks at an order and orders again', async ({ page, browser }, info) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const name = unique('Portal Customer')
  const email = `${name.toLowerCase().replace(/\W+/g, '-')}@example.test`
  const customer = await create(page, 'contacts.contact', { name, kind: 'ORGANISATION', customer: true, email })
  const order = await create(page, 'sales.order', { contactId: customer, lines: [{ description: 'Oak bench', quantity: 2, price: 120 }] })
  await page.goto(`/r/sales.order/${order}`)
  await page.getByRole('button', { name: 'Confirm order' }).click()
  await expect(page.getByText('Confirmed').first()).toBeVisible()

  await page.goto(`/r/contacts.contact/${customer}`)
  await page.getByRole('link', { name: 'Give access' }).click()
  await expect(page.getByLabel('Email they sign in with (required)')).toHaveValue(email)
  await page.getByLabel('Name (required)').fill('Pia')
  await page.getByRole('button', { name: 'Save' }).first().click()
  await expect(page.getByRole('button', { name: 'Send invitation' })).toBeVisible()
  const { url } = await (await page.request.get('/api/contacts/portal')).json()

  const context = await browser.newContext({ ...info.project.use, storageState: undefined })
  const guest = await context.newPage()
  await guest.goto(url)
  await guest.getByLabel('Email (required)').fill(email)
  await guest.getByRole('button', { name: 'Send me a code' }).click()
  let code = ''
  await expect.poll(async () => {
    const found = await (await guest.request.get(`${process.env.MAIL_URL}/api/v1/search?query=${encodeURIComponent(`to:${email} subject:code`)}`)).json()
    return (code = (found.messages?.[0]?.Subject ?? '').replace(/\D/g, ''))
  }, { timeout: 15_000 }).toMatch(/^\d{6}$/)
  await guest.getByLabel('Code from the email (required)').fill(code)
  await guest.getByRole('button', { name: 'Sign in' }).click()
  await expect(guest.getByRole('heading', { name: 'Hello Pia' })).toBeVisible()
  await expect(guest.getByText('240.00')).toBeVisible()
  await noSidewaysScroll(guest)
  await guest.screenshot({ path: `test-results/shots/portal-${info.project.name}.png`, fullPage: true })
  await guest.getByRole('button', { name: 'Order again' }).click()
  await guest.getByLabel('Anything that is different this time?').fill('Three this time')
  await guest.getByRole('button', { name: 'Send', exact: true }).click()
  await expect(guest.getByText(/We check it and send you a quote/)).toBeVisible()
  await guest.getByRole('button', { name: 'Open', exact: true }).click()
  await expect(guest.frameLocator('iframe').getByText('Oak bench').first()).toBeVisible()
  await guest.goBack()
  await guest.getByRole('button', { name: 'Sign out' }).click()
  await expect(guest.getByRole('heading', { name: 'Sign in' })).toBeVisible()
  await context.close()
})

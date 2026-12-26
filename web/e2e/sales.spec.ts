import { expect, test } from '@playwright/test'
import { create, emailedLink, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('a customer accepts a quote by email, and it becomes an order and an invoice', async ({ page, browser }) => {
  test.setTimeout(90_000)
  await page.goto('/')
  const email = `${unique('buyer').replace(' ', '')}@example.test`
  const customer = await create(page, 'contacts.contact', { name: unique('Hall owners'), kind: 'ORGANISATION', customer: true, email })
  const quote = await create(page, 'sales.quote', {
    contactId: customer, title: 'New hall', billing: 'ORDER',
    lines: [{ description: 'Build the hall', price: 900, section: 'Building' }, { description: 'Paint the hall', price: 100, section: 'Extras', optional: true }],
  })
  await page.goto(`/r/sales.quote/${quote}`)
  await expect(page.getByLabel('Prices, stock and credit')).toContainText('No limit')
  await page.getByRole('button', { name: 'Finish quote' }).click()
  await expect(page.getByRole('heading', { level: 1 })).toContainText(/QT-/)
  await page.getByRole('button', { name: 'Email to customer' }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Email to customer' }).click()
  await noSidewaysScroll(page)

  const outside = await browser.newContext()
  const their = await outside.newPage()
  await their.goto(await emailedLink(email))
  await expect(their.frameLocator('iframe').getByText('Extras')).toBeVisible()
  await their.getByLabel(/Paint the hall/).check()
  await their.getByLabel('Your name').fill('Rima')
  await their.getByRole('button', { name: 'Accept the quote' }).click()
  await expect(their.getByRole('button', { name: 'Accept the quote' })).toBeHidden()
  await noSidewaysScroll(their)
  await outside.close()

  await page.reload()
  await page.getByRole('tab', { name: 'Linked' }).click()
  await page.getByLabel('About this record').getByRole('link', { name: 'Draft' }).click()
  await page.getByRole('button', { name: 'Confirm order' }).click()
  await expect(page.getByRole('heading', { level: 1 })).toContainText(/SO-/)
  await page.getByRole('button', { name: 'Start an invoice' }).click()
  await noSidewaysScroll(page)
  await page.getByLabel('Documents').getByRole('link', { name: /Invoice/ }).click()
  await page.getByRole('button', { name: 'Post' }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Post' }).click()
  await expect(page.getByRole('heading', { level: 1 })).toContainText(/INV-/)
  await expect(page.getByText('1,000.00').first()).toBeVisible()
  await page.goto('/sales/settings')
  await expect(page.getByLabel('Days a quote is good for')).toHaveValue(/\d+/)
  await noSidewaysScroll(page)
})

test('an offer gives free pieces on an order', async ({ page }) => {
  await page.goto('/')
  const unit = await create(page, 'catalogue.unit', { name: unique('Bag'), symbol: 'bag' })
  const item = await create(page, 'catalogue.item', { name: unique('Coffee'), kind: 'SERVICE', state: 'ACTIVE', unitId: unit, salesPrice: 50 })
  const offer = unique('Five plus one')
  await create(page, 'sales.offer', { name: offer, kind: 'FREE', startsOn: '2026-01-01', buy: 5, free: 1, itemId: item })
  const customer = await create(page, 'contacts.contact', { name: unique('Coffee shop'), kind: 'ORGANISATION', customer: true })
  const order = await create(page, 'sales.order', { contactId: customer, offers: true, lines: [{ itemId: item, quantity: 10 }] })
  await page.goto(`/r/sales.order/${order}`)
  await expect(page.getByText(`free: ${offer}`).first()).toBeVisible()
  await expect(page.getByText('500.00').first()).toBeVisible()
  await noSidewaysScroll(page)
  await page.goto('/r/sales.offer/new')
  await expect(page.getByLabel('First day (required)')).toBeVisible()
  await noSidewaysScroll(page)
})

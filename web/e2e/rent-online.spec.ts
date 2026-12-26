import { expect, test } from '@playwright/test'
import { change, create, dayAhead, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('a customer rents online', async ({ page, browser }, info) => {
  await page.goto('/rental/settings')
  const on = page.getByLabel('Customers can ask for a rental online')
  await expect(on).toBeVisible()
  if (!(await on.isChecked())) await on.check()
  const address = new URL((await page.getByRole('link', { name: /\/rent\// }).getAttribute('href'))!).pathname
  await page.getByRole('button', { name: 'Save' }).click()
  await expect(page.getByText('Saved', { exact: true })).toBeVisible()
  const name = unique('Garden party tent')
  const rate = await create(page, 'rental.rate', { name: unique('Tents'), prices: [{ per: 'DAY', price: 80 }] })
  const item = await create(page, 'rental.item', { name, kind: 'COUNTED', stock: 3, rateId: rate, deposit: 100, online: true, about: 'For 30 people. Two of you can put it up in an hour.' })

  const visitor = await browser.newContext({ ...info.project.use, storageState: undefined })
  const customer = await visitor.newPage()
  await customer.goto(address)
  await customer.getByLabel('From').fill(dayAhead(3))
  await customer.getByLabel('Until').fill(dayAhead(5))
  // Other tests give units a branch, and from then on the page asks for one.
  const place = customer.getByLabel('Pick up in')
  if (await place.count()) await place.selectOption({ index: 1 })
  const tent = customer.getByRole('listitem').filter({ hasText: name })
  await expect(tent.getByText('3 free')).toBeVisible()
  await tent.getByRole('button', { name: `One ${name} more` }).click()
  await customer.getByLabel('Your name').fill('Rolf')
  await customer.getByLabel('Email').fill(`${unique('rolf').replaceAll(' ', '-').toLowerCase()}@example.test`)
  await noSidewaysScroll(customer)
  await customer.screenshot({ path: `test-results/shots/rent-online-${info.project.name}.png`, fullPage: true })
  await customer.getByRole('button', { name: 'Send me the quote' }).click()
  await expect(customer.getByText('Your quote is on its way')).toBeVisible()
  await customer.goto(address)
  await expect(customer.getByLabel('From')).toBeVisible()
  await customer.getByLabel('From').fill(dayAhead(-3))
  await customer.getByLabel('Until').fill(dayAhead(5))
  if (await place.count()) await place.selectOption({ index: 1 })
  await expect(customer.getByRole('alert')).toContainText('has passed')
  await visitor.close()
  // Other runs should not find an ever longer page.
  await change(page, 'rental.item', item, { online: false })
})

import { expect, test, type Page } from '@playwright/test'
import { create, dayAhead, emailedLink, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })
const DAYS = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY']

async function two(page: Page) {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const scheduleId = await create(page, 'bookings.schedule', { name: unique('Salon hours'), hours: DAYS.map((weekday) => ({ weekday, opens: '09:00', closes: '17:00' })) })
  const people: string[] = []
  const names = [unique('Haircut'), unique('Manicure')]
  for (const name of names) {
    const resource = await create(page, 'bookings.resource', { name: unique('Stylist'), kind: 'PERSON', scheduleId })
    people.push(resource)
    await create(page, 'bookings.service', { name, kind: 'ONE', minutes: 45, stepMinutes: 45, price: '30', online: true, needs: [{ need: 'Who', resourceId: resource }] })
  }
  return Object.assign(names, { people })
}

test('the desk books two services after each other', async ({ page }, info) => {
  const names = await two(page)
  const customer = unique('Visit Guest')
  await create(page, 'contacts.contact', { name: customer, kind: 'PERSON', customer: true })
  await page.goto(`/bookings/calendar?day=${dayAhead(4)}`)
  await page.getByRole('button', { name: 'Several services' }).click()
  const dialog = page.getByRole('dialog')
  for (const [label, text] of [['Customer (required)', customer], ['Service 1', names[0]!], ['Service 2', names[1]!]] as const) {
    await dialog.getByRole('combobox', { name: label }).fill(text)
    await page.getByRole('option', { name: text }).first().click()
  }
  await dialog.getByRole('button', { name: /^09:45/ }).click()
  await expect(dialog.getByText('You are done at 11:15. No waiting.')).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/visit-desk-${info.project.name}.png` })
  await dialog.getByRole('button', { name: 'Book all' }).click()
  await expect(dialog).toBeHidden()
  await page.goto(`/bookings/calendar?day=${dayAhead(4)}&view=week&who=${names.people[0]}`)
  await page.getByRole('button', { name: new RegExp(`^${customer}, `) }).first().click()
  await page.getByRole('dialog').getByRole('link', { name: 'Everything about it' }).click()
  await expect(page.getByRole('region', { name: 'Same visit' })).toBeVisible()
  await noSidewaysScroll(page)
})

test('a customer books two services in one visit', async ({ page }, info) => {
  const names = await two(page)
  const settings = await (await page.request.get('/api/bookings/settings')).json()
  test.skip(!settings.values.pageOn, 'the booking page is switched off')
  await page.goto(settings.page)
  await page.getByRole('button', { name: 'Book several services in one visit' }).click()
  for (const name of names) await page.getByRole('checkbox', { name: new RegExp(name) }).check()
  await page.getByRole('button', { name: 'Day after' }).click()
  await page.getByRole('group', { name: 'Start of the visit' }).getByRole('button').first().click()
  await expect(page.getByText(/Together .*60\.00/)).toBeVisible()
  const email = `${unique('visit').toLowerCase().replace(/\W+/g, '-')}@example.test`
  await page.getByLabel(/^(Your )?name/i).first().fill('Vera Visit')
  await page.getByLabel(/^(Your )?email/i).first().fill(email)
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/visit-open-${info.project.name}.png`, fullPage: true })
  await page.getByRole('button', { name: 'Book now' }).click()
  await expect(page.getByText('Your visit is confirmed')).toBeVisible()
  expect(await emailedLink(email)).toContain('/open/bookings/my/')
})

test('the front desk and the booking page show one branch', async ({ page }, info) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const towns = [unique('Harbour'), unique('Airport')]
  const scheduleId = await create(page, 'bookings.schedule', { name: unique('Branch hours'), hours: DAYS.map((weekday) => ({ weekday, opens: '09:00', closes: '17:00' })) })
  const services: string[] = []
  const people: string[] = []
  for (const town of towns) {
    const branchId = await create(page, 'organisation.branch', { name: town })
    const person = unique('Guide')
    const resource = await create(page, 'bookings.resource', { name: person, kind: 'PERSON', scheduleId, branchId })
    const name = unique('Tour')
    await create(page, 'bookings.service', { name, kind: 'ONE', minutes: 60, price: '50', online: true, branchId, needs: [{ need: 'Guide', resourceId: resource }] })
    services.push(name)
    people.push(person)
  }
  await page.goto('/bookings/calendar')
  await page.getByLabel('Branch').selectOption({ label: towns[0]! })
  if (info.project.name === 'desktop') {
    await expect(page.getByText(people[0]!).first()).toBeAttached()
    await expect(page.getByText(people[1]!)).toHaveCount(0)
  }
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/branch-desk-${info.project.name}.png` })
  const settings = await (await page.request.get('/api/bookings/settings')).json()
  test.skip(!settings.values.pageOn, 'the booking page is switched off')
  await page.goto(settings.page)
  await page.getByLabel('Where would you like to come?').selectOption(towns[1]!)
  await expect(page.getByRole('button', { name: new RegExp(services[1]!) })).toContainText(towns[1]!)
  await expect(page.getByRole('button', { name: new RegExp(services[0]!) })).toHaveCount(0)
  await noSidewaysScroll(page)
})

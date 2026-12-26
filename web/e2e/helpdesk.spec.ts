import { expect, test, type Page } from '@playwright/test'
import { create, emailedLink, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

/** Lists on a phone are cards, so a ticket is opened by its address. */
async function open(page: Page, subject: string) {
  const id = await page.evaluate(async (subject) => {
    const answer = await fetch('/api/records/helpdesk.ticket/find', { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') }, body: JSON.stringify({ filters: [{ field: 'subject', operator: 'is', value: subject }] }) })
    return (await answer.json()).rows[0].id as string
  }, subject)
  await page.goto(`/r/helpdesk.ticket/${id}`)
  return id
}

test('a customer asks in the web form, is answered, and says how it went', async ({ page, browser }) => {
  test.setTimeout(120_000)
  await page.goto('/helpdesk/settings')
  await expect(page.getByRole('heading', { name: 'Help desk settings' })).toBeVisible()
  await noSidewaysScroll(page)
  const helpPage = new URL((await page.getByText('Your help page').locator('..').getByRole('link').getAttribute('href'))!).pathname

  // The customer has no account.
  const outside = await browser.newContext()
  const their = await outside.newPage()
  const subject = unique('Broken lamp')
  const email = `${unique('customer').replace(' ', '')}@example.test`
  await their.goto(helpPage)
  await their.getByLabel('Search the help articles').fill('damaged')
  await expect(their.getByRole('link', { name: /When will I get my invoice/ })).toBeHidden()
  await noSidewaysScroll(their)
  await their.getByRole('link', { name: /How to report damaged goods/ }).click()
  await their.getByRole('button', { name: 'Yes' }).click()
  await expect(their.getByText('Thank you for telling us.')).toBeVisible()
  await their.getByRole('link', { name: 'Ask us something' }).click()
  await their.getByRole('button', { name: 'Send' }).click()
  await expect(their.getByText('Enter your name.')).toBeVisible()
  await their.getByLabel('Your name').fill('Rima Das')
  await their.getByLabel('Email').fill(email)
  await their.getByLabel('In a few words').fill(subject)
  await their.getByLabel('Tell us more').fill('It arrived <b>broken</b>.')
  await their.getByRole('button', { name: 'Send' }).click()
  await expect(their.getByText('Thank you, we have it')).toBeVisible()

  await open(page, subject)
  const talk = page.getByRole('region', { name: 'Conversation' })
  await expect(talk).toContainText('It arrived <b>broken</b>.')
  const targets = page.getByRole('region', { name: 'Targets' })
  await expect(targets).toContainText(/Due in \d+ (hour|minute)/)
  await targets.getByText('Why?').first().click()
  await expect(targets).toContainText('Working hours in')
  await expect(targets).toContainText('How it was counted')
  await page.getByRole('button', { name: 'Private note' }).click()
  await page.getByLabel('Your note').fill('SECRET, check the stock first')
  await page.getByRole('button', { name: 'Save note' }).click()
  await expect(talk).toContainText('SECRET, check the stock first')
  await page.getByRole('button', { name: 'Answer the customer' }).click()
  await page.getByLabel('Use a saved reply').selectOption({ label: 'We are looking into it' })
  await expect(page.getByLabel('Your answer')).toHaveValue(/^Hello Rima,/)
  await page.getByLabel('After sending').selectOption('SOLVED')
  await page.getByRole('button', { name: 'Send', exact: true }).click()
  await expect(talk).toContainText(`Sent to ${email}`)
  await expect(page.getByText('Solved', { exact: true }).first()).toBeVisible()
  await expect(targets).toContainText('Kept, in')
  await noSidewaysScroll(page)

  await their.goto(await emailedLink(email))
  await expect(their.getByRole('heading', { name: subject })).toBeVisible()
  await expect(their.getByText('Thank you for telling us. We are looking into it')).toBeVisible()
  await expect(their.getByText('SECRET')).toHaveCount(0)
  await their.getByRole('radio', { name: 'Good', exact: true }).check({ force: true })
  await their.getByRole('button', { name: 'Send' }).first().click()
  await expect(their.getByText('Thank you for telling us how we did.')).toBeVisible()
  await noSidewaysScroll(their)
  await their.getByLabel('Not solved? Write to us and we will open it again').fill('It is still dark')
  await their.getByRole('button', { name: 'Send' }).click()
  await expect(their.getByText('We are working on it')).toBeVisible()
  await outside.close()

  await page.reload()
  await expect(talk).toContainText('It is still dark')
})

test('tickets of one customer are merged and split', async ({ page }) => {
  test.setTimeout(90_000)
  await page.goto('/')
  const email = `${unique('customer').replace(' ', '')}@example.test`
  const [one, two] = [unique('First chair'), unique('Second chair')]
  const first = await create(page, 'helpdesk.ticket', { subject: one, description: 'The first chair', requesterEmail: email })
  const second = await create(page, 'helpdesk.ticket', { subject: two, description: 'The second chair', requesterEmail: email })
  await page.goto(`/r/helpdesk.ticket/${second}`)
  await expect(page.getByRole('region', { name: 'Customer' })).toContainText(one)
  await page.getByRole('button', { name: 'More' }).click()
  await page.getByRole('menuitem', { name: 'Merge into another ticket' }).click()
  // The menu gives the focus back while it closes, which ends a search that has just begun.
  await expect(async () => {
    await page.getByRole('dialog').getByRole('combobox').fill(one)
    await page.getByRole('option', { name: one }).click({ timeout: 2000 })
  }).toPass()
  await page.getByRole('dialog').getByRole('button', { name: 'Merge' }).click()
  await expect(page).toHaveURL(new RegExp(first))
  const talk = page.getByRole('region', { name: 'Conversation' })
  await expect(talk).toContainText('The first chair')
  await expect(talk).toContainText('The second chair')

  await page.getByRole('button', { name: 'More' }).click()
  await page.getByRole('menuitem', { name: 'Split' }).click()
  await page.getByLabel('Subject of the new ticket').fill('Only the second chair')
  await page.getByRole('dialog').getByRole('checkbox', { name: /The second chair/ }).check()
  await page.getByRole('dialog').getByRole('button', { name: 'Split' }).click()
  await expect(page.getByRole('heading', { name: 'Only the second chair', level: 1 })).toBeVisible()
  await expect(talk).not.toContainText('The first chair')

  // Someone else begins to write on the same ticket.
  await page.route('**/here', (route) => route.fulfill({ json: [{ name: 'Rafi Khan', writing: true }] }))
  await page.getByLabel('Your answer').fill('On its way')
  await expect(page.getByText('Rafi Khan is writing an answer now.')).toBeVisible()
  await page.getByLabel('Your answer').fill('')

  const details = page.getByRole('form', { name: 'Details' })
  await details.getByLabel('Priority').selectOption('URGENT')
  await details.getByRole('button', { name: 'Save' }).click()
  await expect(details.getByRole('button', { name: 'Save' })).toBeHidden()
  await noSidewaysScroll(page)

  await page.goto(`/r/helpdesk.ticket/${second}`)
  await expect(page.getByText('This was merged into another ticket.')).toBeVisible()
  await expect(page.getByLabel('Your answer')).toHaveCount(0)
})

test('a new ticket is written by hand', async ({ page }) => {
  await page.goto('/r/helpdesk.ticket/new')
  const subject = unique('They called')
  await page.getByLabel('Subject').fill(subject)
  await page.getByLabel('What did the customer ask?').fill('Please call back')
  await page.getByRole('button', { name: 'Save' }).click()
  await expect(page.getByRole('heading', { name: subject })).toBeVisible()
  await expect(page.getByText('There is no email address, so nothing is sent.')).toBeVisible()
  await noSidewaysScroll(page)
})

test('a ticket shows the support plan of the customer', async ({ page }) => {
  await page.goto('/')
  const customer = await create(page, 'contacts.contact', { name: unique('Covered'), kind: 'PERSON', customer: true })
  const name = unique('Gold')
  const plan = await create(page, 'helpdesk.support_plan', { name, tickets: 5 })
  await create(page, 'helpdesk.support_contract', { contactId: customer, planId: plan })
  const ticket = await create(page, 'helpdesk.ticket', { subject: unique('Printer'), contactId: customer })
  await page.goto(`/r/helpdesk.ticket/${ticket}`)
  await expect(page.getByRole('region', { name: 'Customer' }).getByText('Ticket 1 of 5 that month')).toBeVisible()
  await noSidewaysScroll(page)
})

test('a colleague asks our own team', async ({ page }) => {
  await page.goto('/helpdesk/ask')
  await expect(page.getByRole('heading', { name: 'Ask our team' })).toBeVisible()
  const team = await page.evaluate(async () => {
    const token = /XSRF-TOKEN=([^;]+)/.exec(document.cookie)![1]!
    return (await (await fetch('/api/records/helpdesk.team/find', { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': token }, body: '{"filters":[]}' })).json()).rows[0].id as string
  })
  const queue = unique('Computers')
  await create(page, 'helpdesk.queue', { name: queue, teamId: team, assignBy: 'HAND', forStaff: true })
  await page.reload()
  const form = page.getByRole('region', { name: 'New request' })
  await expect(form.getByLabel('In a few words (required)')).toBeVisible()
  const which = form.getByLabel('Who should help? (required)')
  if (await which.isVisible()) await which.selectOption({ label: queue })
  const subject = unique('My mouse broke')
  await form.getByLabel('In a few words (required)').fill(subject)
  await form.getByLabel('Tell us more (required)').fill('It does not move.')
  await form.getByRole('button', { name: 'Send' }).click()
  await expect(page.getByRole('region', { name: 'My requests' }).getByText(subject)).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/staff-desk-${page.viewportSize()!.width}.png`, fullPage: true })
})

import { expect, test } from '@playwright/test'
import { create, emailedLink, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('a web form becomes a lead, the lead a deal, and the deal is won', async ({ page, browser, isMobile }) => {
  test.setTimeout(120_000)
  await page.goto('/')
  const person = unique('Robin Example')
  const email = `${unique('robin').replace(' ', '')}@example.test`
  const form = await create(page, 'crm.web_form', { name: unique('Fair'), title: 'Ask us anything' })
  await page.goto(`/r/crm.web_form/${form}`)
  const address = await page.getByLabel('Address of the form').inputValue()

  // Somebody without an account.
  const outside = await browser.newContext()
  const their = await outside.newPage()
  await their.goto(new URL(address).pathname)
  await their.getByRole('button', { name: 'Send' }).click()
  await expect(their.getByText('Enter your name.')).toBeVisible()
  await their.getByLabel('Your name').fill(person)
  await their.getByLabel('Email').fill(email)
  await their.getByLabel('What can we do for you?').fill('Do you print posters?')
  await noSidewaysScroll(their)
  await their.getByRole('button', { name: 'Send' }).click()
  await expect(their.getByText('We will answer soon.')).toBeVisible()

  await page.goto('/r/crm.lead')
  await page.getByLabel('Search leads').fill(person)
  await page.getByRole('link', { name: person }).click()
  const timeline = page.getByLabel('Timeline', { exact: true })
  await expect(timeline).toContainText('Do you print posters?')
  await timeline.getByRole('button', { name: 'Call', exact: true }).click()
  await timeline.getByLabel('What').fill('Asked what they need')
  await timeline.getByRole('button', { name: 'Add call' }).click()
  await expect(timeline.getByRole('link', { name: 'Asked what they need' })).toBeVisible()
  await noSidewaysScroll(page)

  await page.getByRole('button', { name: 'Convert' }).click()
  const deal = unique('Posters')
  await page.getByRole('dialog').getByLabel('Name of the deal').fill(deal)
  await page.getByRole('dialog').getByRole('button', { name: 'Convert' }).click()
  await expect(page.getByRole('heading', { level: 1, name: deal })).toBeVisible()
  await expect(timeline).toContainText('Asked what they need')

  // The board: by hand on a computer, with the list of stages on a phone and by keyboard.
  await page.goto('/r/crm.deal')
  const stage = (name: string) => page.getByRole('region', { name, exact: true })
  const card = page.getByRole('listitem').filter({ hasText: deal })
  await expect(stage('New').getByText(deal)).toBeVisible()
  if (isMobile) await page.getByLabel(`Move ${deal}`).selectOption({ label: 'Talking' })
  else {
    // Cards can be dragged once the page knows that this person may change deals.
    await expect(page.getByLabel(`Move ${deal}`)).toBeVisible()
    await page.waitForLoadState('networkidle')
    // Like a hand: the card moves a little before the page scrolls to the other column.
    await card.locator('p').first().hover()
    await page.mouse.down()
    const at = (await card.locator('p').first().boundingBox())!
    await page.mouse.move(at.x + at.width / 2 + 15, at.y + 15, { steps: 5 })
    await stage('Talking').getByRole('heading').hover()
    await stage('Talking').getByRole('heading').hover()
    await page.mouse.up()
  }
  await expect(stage('Talking').getByText(deal)).toBeVisible()
  await page.getByLabel(`Move ${deal}`).selectOption({ label: 'Offer sent' })
  const dialog = page.getByRole('dialog')
  await expect(dialog).toContainText('Offer sent needs a little more')
  await dialog.getByLabel('Value').fill('750')
  await dialog.getByRole('button', { name: 'Move to Offer sent' }).click()
  await expect(dialog.getByText('Fill this in before')).toBeVisible()
  await dialog.getByLabel('Expected on').fill('2099-01-15')
  await dialog.getByRole('button', { name: 'Move to Offer sent' }).click()
  await expect(stage('Offer sent').getByText(deal)).toBeVisible()
  await noSidewaysScroll(page)

  await page.goto('/reports/crm.forecast')
  await expect(page.getByRole('link', { name: deal })).toBeVisible()

  await page.goto('/r/crm.deal')
  await page.getByRole('link', { name: deal }).click()
  await expect(page.getByLabel('Stages', { exact: true })).toContainText('Offer sent')

  // An email, and a person who wants no more of them.
  await page.getByRole('button', { name: 'Write an email' }).click()
  await dialog.getByLabel('Subject').fill('Our posters')
  await dialog.getByLabel('Text', { exact: true }).fill('Here is what we can do.')
  await dialog.getByRole('button', { name: 'Send' }).click()
  await expect(timeline).toContainText('Our posters')
  await their.goto(new URL(await emailedLink(email)).pathname)
  await their.getByRole('button', { name: 'Stop the emails' }).click()
  await expect(their.getByRole('heading', { name: 'You get no more emails' })).toBeVisible()
  await outside.close()
  await page.getByRole('button', { name: 'Write an email' }).click()
  await expect(dialog).toContainText('asked for no more emails')
  await page.keyboard.press('Escape')

  await page.getByLabel('Next step', { exact: true }).fill('Send the invoice')
  await page.getByRole('button', { name: 'Save', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Save', exact: true })).toBeDisabled()
  await page.getByRole('button', { name: 'Won', exact: true }).click()
  await dialog.getByRole('button', { name: 'Mark as won' }).click()
  await expect(page.getByText('This deal is won.')).toBeVisible()
  await noSidewaysScroll(page)
})

test('a person gets a calendar address, and the owner orders stages', async ({ page }) => {
  await page.goto('/crm/calendar')
  // The other browser of these tests may make a new address for the same person in between.
  await expect(async () => {
    const made = page.waitForResponse((r) => r.request().method() === 'POST' && r.url().includes('/calendar'))
    await page.getByRole('button', { name: /Make (my|a new) address/ }).click()
    await made
    const address = await page.getByLabel('Your calendar address').inputValue()
    const answer = await page.request.get(new URL(address).pathname)
    expect(answer.headers()['content-type']).toContain('text/calendar')
    expect(await answer.text()).toContain('BEGIN:VCALENDAR')
  }).toPass({ timeout: 10_000 })
  await noSidewaysScroll(page)

  const pipeline = await create(page, 'crm.pipeline', { name: unique('Fairs'), position: 99 })
  for (const label of ['Meet', 'Agree']) await create(page, 'crm.stage', { pipelineId: pipeline, label })
  await page.goto(`/r/crm.pipeline/${pipeline}`)
  const stages = page.getByLabel('Stages', { exact: true })
  await stages.getByRole('button', { name: 'Move Agree up' }).click()
  await expect(stages.getByRole('listitem').first()).toContainText('Agree')
  await stages.getByRole('link', { name: 'Open board' }).click()
  await expect(page.getByRole('main').getByRole('region').first()).toContainText('Agree')
  await page.getByRole('button', { name: 'Show as list' }).click()
  await expect(page.getByLabel('Search deals')).toBeVisible()
  await noSidewaysScroll(page)
})

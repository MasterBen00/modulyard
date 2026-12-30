import { expect, test } from '@playwright/test'
import { emailedLink, noSidewaysScroll, unique } from './help'

// A company of its own, as the sample companies did all of it long ago.
test.use({ storageState: { cookies: [], origins: [] } })

test('a new owner follows the first steps, and they tick themselves', async ({ page, browser }, info) => {
  test.setTimeout(90_000)
  const email = `${unique('steps').replace(' ', '-')}@example.test`
  const password = unique('a long test phrase')
  await page.goto('/sign-up')
  await page.getByLabel('Your name').fill('Noor Owner')
  await page.getByLabel('Email').fill(email)
  await page.getByLabel('Password').fill(password)
  await page.getByLabel('Company name').fill(unique('Steps company'))
  await page.getByRole('button', { name: 'Create account' }).click()
  await page.getByRole('button', { name: 'Finish setup' }).click()

  const card = page.getByRole('region', { name: 'First steps' })
  await expect(card).toContainText(/^First steps1 of \d+ done/)
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/first-steps-home-${info.project.name}.png` })
  await card.getByRole('link', { name: /Set up the money/ }).click()
  await page.getByRole('button', { name: 'Set up accounting' }).click()
  await expect(page.getByRole('button', { name: 'Set up accounting' })).toHaveCount(0)

  await page.goto('/first-steps')
  const main = page.getByRole('main')
  await expect(main.getByRole('link', { name: /Set up the money ?, done/ })).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/first-steps-${info.project.name}.png`, fullPage: true })
  await main.getByRole('link', { name: /Add your first contact ?, not done yet/ }).click()
  await page.getByRole('textbox', { name: 'Name' }).first().fill('Harbour Tea')
  await page.getByLabel('Kind').first().selectOption('Organisation')
  await page.getByRole('button', { name: 'Save' }).click()
  await expect(page.getByRole('heading', { name: 'Harbour Tea', level: 1 })).toBeVisible()
  await page.goto('/first-steps')
  await expect(main.getByRole('link', { name: /Add your first contact ?, done/ })).toBeVisible()

  // Every step leads to a place that opens.
  const steps = await main.getByRole('link', { name: /not done yet/ }).evaluateAll((all) => all.map((a) => a.getAttribute('href')!))
  expect(steps.length).toBeGreaterThan(30)
  for (const to of steps) {
    await page.goto(to)
    await expect(page.getByRole('main').getByRole('heading', { level: 1 }).first(), to).toBeVisible()
    await expect(page.getByRole('main').getByText(/not found|page does not exist/i), to).toHaveCount(0)
  }

  // Somebody who is invited has other things to do.
  const worker = `${unique('worker').replace(' ', '-')}@example.test`
  await page.goto('/settings/members')
  await page.getByRole('button', { name: 'Invite someone' }).click()
  await page.getByRole('dialog').getByLabel('Email').fill(worker)
  await page.getByRole('dialog').getByLabel('Role').selectOption('Staff')
  await page.getByRole('button', { name: 'Send invitation' }).click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  const theirs = await (await browser.newContext({ storageState: { cookies: [], origins: [] } })).newPage()
  await theirs.goto(await emailedLink(worker))
  await theirs.getByLabel('Your name').fill('Wren Worker')
  await theirs.getByLabel('Password').fill(password)
  await theirs.getByRole('button', { name: 'Join' }).click()
  await expect(theirs.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  await expect(theirs.getByRole('region', { name: 'First steps' })).toHaveCount(0)
  await theirs.context().close()

  await page.goto('/')
  await card.getByRole('button', { name: 'Hide' }).click()
  await expect(card).toHaveCount(0)
  await page.goto('/first-steps')
  await page.getByRole('button', { name: 'Show on the home page' }).click()
  await expect(page.getByText('Shown on the home page', { exact: true })).toBeVisible()
  await page.goto('/')
  await expect(card).toBeVisible()
})

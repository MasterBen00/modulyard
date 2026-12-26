import { expect, test } from '@playwright/test'
import { noSidewaysScroll, SIGNED_IN } from './help'

test.use({ storageState: SIGNED_IN })

test('an owner sets up the company sign-in and the directory', async ({ page }, info) => {
  await page.goto('/settings/sign-in')
  await page.getByLabel('Your email addresses end with').fill('not an ending')
  await page.getByRole('button', { name: 'Save' }).click()
  await expect(page.getByText('Enter the part after the @')).toBeVisible()
  await page.getByLabel('Your email addresses end with').fill('modulyard.test')
  await page.getByLabel('People can sign in this way').check()
  await page.getByLabel('Client ID').fill('our-app')
  await page.getByLabel('Client secret').fill('something')
  await page.getByLabel('Address of the service').fill('https://nothing.invalid')
  await page.getByRole('button', { name: 'Save' }).click()
  await expect(page.getByText('No sign-in service answers at this address.')).toBeVisible()
  const directory = page.getByRole('region', { name: 'Company directory' })
  await directory.getByRole('button', { name: /Make a (new )?key/ }).click()
  await expect(directory.getByText('Your key. It is not shown again.')).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/company-sign-in-${info.project.name}.png`, fullPage: true, mask: [directory.locator('code').last()] })
  await directory.getByRole('button', { name: 'Take the access back' }).click()
  await expect(directory.getByRole('button', { name: 'Make a key' })).toBeVisible()
})

test('the sign-in page says why somebody did not get in', async ({ browser }, info) => {
  const page = await (await browser.newContext({ ...info.project.use, storageState: { cookies: [], origins: [] } })).newPage()
  await page.goto('/sign-in?stopped=stranger&company=019b0000-0000-7000-8000-000000000000')
  await expect(page.getByRole('alert')).toContainText('You are not a member of this company yet')
  await page.screenshot({ path: `test-results/shots/sign-in-stopped-${info.project.name}.png` })
  await page.getByRole('link', { name: 'Sign in through your company' }).click()
  await expect(page.getByRole('alert')).toContainText('does not use its own sign-in any more')
})

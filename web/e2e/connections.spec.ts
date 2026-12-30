import { expect, test, type Page } from '@playwright/test'
import { noSidewaysScroll, SIGNED_IN } from './help'

test.use({ storageState: SIGNED_IN })

async function fits(page: Page) {
  const usual = page.viewportSize()!
  await noSidewaysScroll(page)
  await page.setViewportSize({ width: 375, height: 812 })
  // The side menu needs a moment to fold away.
  await expect(() => noSidewaysScroll(page)).toPass({ timeout: 3_000 })
  await page.setViewportSize(usual)
}

test('a service is signed in to, its list is matched, tried and read', async ({ page, isMobile }) => {
  // A company has one service of a kind, so two of these at once would disconnect each other. Phone width is checked below.
  test.skip(isMobile)
  await page.goto('/settings/connections')
  const main = page.getByRole('main')
  await expect(main.getByRole('heading', { name: 'Connections' })).toBeVisible()
  const service = page.getByRole('list', { name: 'Connected services' }).getByRole('listitem').filter({ hasText: 'Practice marketplace service' })
  await expect(main.getByText('Nothing connected yet').or(page.getByRole('list', { name: 'Connected services' }))).toBeVisible()
  // An earlier run may have left it connected.
  if (await service.count()) {
    await service.getByRole('button', { name: 'Disconnect' }).click()
    await expect(service).toHaveCount(0)
  }
  await page.getByRole('button', { name: 'Connect a service' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('Service').selectOption({ label: 'Practice marketplace service' })
  await dialog.getByLabel('Account name').fill('shop')
  await dialog.getByLabel('Key', { exact: true }).fill('live-key')
  await dialog.getByRole('button', { name: 'Go on to sign in' }).click()
  await expect(dialog.getByText('This is a live key')).toBeVisible()
  await dialog.getByLabel('Key', { exact: true }).fill('test-key')
  await dialog.getByRole('button', { name: 'Go on to sign in' }).click()
  await expect(page.getByText('You are signed in', { exact: true })).toBeVisible()
  await service.getByRole('button', { name: 'Test', exact: true }).click()
  await expect(page.getByText('It works', { exact: true })).toBeVisible()
  await fits(page)

  await service.getByRole('link', { name: 'Keep a list the same' }).click()
  await page.getByLabel('Becomes').selectOption({ label: 'Contacts' })
  await expect(page.getByLabel('Name comes from', { exact: true })).toHaveValue('name')
  await page.getByLabel('Email comes from', { exact: true }).selectOption('contact.mail')
  await page.getByLabel('Find records that exist already by').selectOption({ label: 'Name' })
  // Their words are not ours. The try says so, and the words can be changed.
  await page.getByRole('button', { name: 'Try the first items' }).click()
  const first = page.getByRole('region', { name: 'First items' })
  await expect(first.getByText('Kind: Choose one from the list.').first()).toBeVisible()
  for (const [i, [theirs, ours]] of ([['business', 'ORGANISATION'], ['private', 'PERSON']] as const).entries()) {
    await page.getByRole('button', { name: 'Change words of Kind' }).click()
    await page.getByLabel(`Kind, their word ${i + 1}`).fill(theirs)
    await page.getByLabel(`Kind, our word ${i + 1}`).selectOption(ours)
  }
  await expect(first).toHaveCount(0)
  await page.getByRole('button', { name: 'Try the first items' }).click()
  await expect(first.getByRole('listitem')).toHaveCount(5)
  await expect(first.getByText('Problem', { exact: true })).toHaveCount(0)
  await fits(page)
  await page.getByRole('button', { name: 'Add a condition' }).click()
  await page.getByLabel('Condition 1, their value').selectOption('name')
  await page.getByLabel('Condition 1, rule').selectOption({ label: 'contains' })
  await page.getByLabel('Condition 1, compared with', { exact: true }).fill('customer 1')
  await page.getByRole('button', { name: 'Try the first items' }).click()
  await expect(first.getByText('Left out', { exact: true })).toHaveCount(4)
  await page.screenshot({ path: 'test-results/shots/sync-conditions.png', fullPage: true })
  await fits(page)
  await page.getByRole('button', { name: 'Remove condition 1' }).click()
  await page.getByLabel('When both sides changed a value').selectOption({ label: 'Theirs wins' })
  await page.getByRole('button', { name: 'Save and start' }).click()
  await expect(main.getByText(/25 (added|changed)|Nothing changed/).first()).toBeVisible({ timeout: 20_000 })
  const diagnostics = page.getByLabel('Sync diagnostics')
  await expect(diagnostics.getByText('No read in progress')).toBeVisible()
  await expect(diagnostics.getByText('Last read without row errors')).toBeVisible()
  await fits(page)
})

test('a service gets limits and a backup', async ({ page, isMobile }) => {
  test.skip(isMobile)
  await page.goto('/settings/connections')
  const services = page.getByRole('list', { name: 'Connected services' }).getByRole('listitem').filter({ hasText: 'Practice map service' })
  await expect(page.getByText('Nothing connected yet').or(page.getByRole('list', { name: 'Connected services' }))).toBeVisible()
  for (let left = await services.count(); left; left--) {
    await services.first().getByRole('button', { name: 'Disconnect' }).click()
    await expect(services).toHaveCount(left - 1)
  }
  const dialog = page.getByRole('dialog')
  for (const second of [false, true]) {
    await page.getByRole('button', { name: 'Connect a service' }).click()
    await dialog.getByLabel('Service').selectOption({ label: 'Practice map service' })
    await expect(dialog.getByText('This becomes the backup.')).toHaveCount(second ? 1 : 0)
    await dialog.getByLabel('Account name').fill('maps')
    await dialog.getByLabel('Key', { exact: true }).fill('test-key')
    await dialog.getByRole('button', { name: 'Connect', exact: true }).click()
    await expect(services).toHaveCount(second ? 2 : 1)
  }
  await expect(services.nth(1).getByText('Backup', { exact: true })).toBeVisible()
  await services.first().getByRole('button', { name: 'Limits' }).click()
  await dialog.getByLabel('Stop after so many uses in a month').fill('0')
  await dialog.getByRole('button', { name: 'Save' }).click()
  await expect(dialog.getByText('Enter 1 or more, or leave it empty.')).toBeVisible()
  await dialog.getByLabel('Stop after so many uses in a month').fill('500')
  await dialog.getByLabel('What one use costs').fill('0.02')
  await page.screenshot({ path: 'test-results/shots/service-limits.png' })
  await dialog.getByRole('button', { name: 'Save' }).click()
  await expect(services.first().getByText('Used 0 of 500 times this month')).toBeVisible()
  await fits(page)
  await services.first().getByRole('button', { name: 'Disconnect' }).click()
  await expect(services).toHaveCount(1)
  await expect(services.getByText('Backup', { exact: true })).toHaveCount(0)
  await services.getByRole('button', { name: 'Disconnect' }).click()
  await expect(services).toHaveCount(0)
})

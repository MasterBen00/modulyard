import { expect, test } from '@playwright/test'
import { noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('the helper looks something up and changes it only after a yes', async ({ page, isMobile }) => {
  // A company has one AI service, so two of these at once would disconnect each other.
  test.skip(isMobile)
  await page.goto('/settings/connections')
  await expect(page.getByText('Nothing connected yet').or(page.getByRole('list', { name: 'Connected services' }))).toBeVisible()
  const service = page.getByRole('list', { name: 'Connected services' }).getByRole('listitem').filter({ hasText: 'Practice AI service' })
  if (!(await service.count())) {
    await page.getByRole('button', { name: 'Connect a service' }).click()
    const dialog = page.getByRole('dialog')
    await dialog.getByLabel('Service').selectOption({ label: 'Claude' })
    await expect(dialog.getByText('are sent to Anthropic')).toBeVisible()
    await dialog.getByLabel('Service').selectOption({ label: 'Practice AI service' })
    await dialog.getByLabel('Account name').fill('helper')
    await dialog.getByLabel('Key', { exact: true }).fill('test-key')
    await dialog.getByLabel('Most to spend in a month').fill('500')
    await dialog.getByRole('button', { name: 'Connect', exact: true }).click()
  }
  await expect(service.getByText('of $500.00 used this month')).toBeVisible()

  const name = unique('Helped branch')
  await page.getByRole('button', { name: 'AI helper' }).click()
  const helper = page.getByRole('region', { name: 'AI helper' })
  await expect(helper.getByRole('button', { name: 'What needs my attention today?' })).toBeVisible()
  await helper.getByLabel('Your question').fill(`use suggest_change {"kind": "CREATE", "type": "organisation.branch", "title": "Add a branch", "values": {"name": "${name}"}}`)
  await helper.getByLabel('Your question').press('Enter')
  const suggestion = helper.getByRole('group', { name: 'Add a branch' })
  await expect(suggestion.getByText(name)).toBeVisible()
  await page.screenshot({ path: test.info().outputPath('helper.png') })
  await suggestion.getByRole('button', { name: 'Accept' }).click()
  await expect(page.getByRole('main').getByRole('heading', { name })).toBeVisible()
  await expect(suggestion.getByText('Done')).toBeVisible()

  // With the record open it offers other questions, and an earlier conversation can be opened and deleted.
  await helper.getByRole('button', { name: 'New conversation' }).click()
  await helper.getByRole('button', { name: 'Sum up this record for me' }).click()
  await expect(helper.getByText('This is a practice helper')).toBeVisible()
  await page.setViewportSize({ width: 375, height: 812 })
  await expect(() => noSidewaysScroll(page)).toPass({ timeout: 3_000 })
  await helper.getByRole('button', { name: 'Earlier conversations' }).click()
  await helper.getByRole('button', { name: 'Delete Sum up this record for me' }).first().click()
  await helper.getByRole('button', { name: 'Close the helper' }).click()
  await expect(helper).toHaveCount(0)
})

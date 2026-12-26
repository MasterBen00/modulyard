import { expect, test } from '@playwright/test'
import { noSidewaysScroll, SIGNED_IN } from './help'

test.use({ storageState: SIGNED_IN })

test('a mailbox that does not answer is explained', async ({ page }, info) => {
  await page.goto('/crm/mailbox')
  await page.getByLabel('Your email address (required)').fill('me@example.test')
  await page.getByLabel('Mail server (IMAP) (required)').fill('imap.invalid')
  await page.getByLabel('Password', { exact: false }).first().fill('not-a-real-one')
  await page.getByRole('button', { name: 'Try and connect' }).click()
  await expect(page.getByRole('form', { name: 'Connect your mailbox' }).locator('[role=alert], .text-bad').first()).toBeVisible({ timeout: 20_000 })
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/own-mailbox-${info.project.name}.png`, fullPage: true })
})

import { expect, test } from '@playwright/test'
import { noSidewaysScroll, SIGNED_IN } from './help'

test.use({ storageState: SIGNED_IN })

test('a mailbox is tried before it is saved', async ({ page }, info) => {
  await page.goto('/settings/mailboxes')
  await page.getByRole('button', { name: 'Add a mailbox' }).click()
  const form = page.getByRole('dialog', { name: 'Add a mailbox' })
  await form.getByLabel('Email address').fill('scans@example.com')
  await form.getByLabel('Mail server (IMAP)').fill('localhost')
  await form.getByLabel('Password').fill('not-a-real-one')
  await form.getByRole('button', { name: 'Try and save' }).click()
  await expect(form).toContainText('could not be reached safely')
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/mailbox-${info.project.name}.png` })
})

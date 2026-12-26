import { expect, test } from '@playwright/test'
import { noSidewaysScroll, SIGNED_IN } from './help'

test.use({ storageState: SIGNED_IN })

test('a passkey is added and signs in without a password', async ({ page, context }, info) => {
  // The browser's own practice device instead of a finger.
  const device = await context.newCDPSession(page)
  await device.send('WebAuthn.enable')
  await device.send('WebAuthn.addVirtualAuthenticator', { options: { protocol: 'ctap2', transport: 'internal', hasResidentKey: true, hasUserVerification: true, isUserVerified: true, automaticPresenceSimulation: true } })
  await page.goto('/settings/account')
  const panel = page.getByRole('region', { name: 'Passkeys' })
  const name = `Practice ${info.project.name}`
  await panel.getByLabel('Name for this one').fill(name)
  await panel.getByLabel('Your password').fill('not my password')
  await panel.getByRole('button', { name: 'Add a passkey' }).click()
  await expect(panel.getByText('That is not your current password.')).toBeVisible()
  await panel.getByLabel('Your password').fill(process.env.SAMPLE_PASSWORD!)
  await panel.getByRole('button', { name: 'Add a passkey' }).click()
  await expect(panel.getByText(name)).toBeVisible()
  await noSidewaysScroll(page)
  await panel.screenshot({ path: `test-results/shots/passkeys-${info.project.name}.png` })

  await context.clearCookies()
  await page.goto('/sign-in')
  await page.screenshot({ path: `test-results/shots/passkey-sign-in-${info.project.name}.png` })
  await page.getByRole('button', { name: 'Use a passkey' }).click()
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeHidden()
  await page.goto('/settings/account')
  await panel.getByRole('button', { name: `Remove ${name}` }).click()
  await expect(panel.getByText(name)).toBeHidden()
})

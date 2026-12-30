import { expect, test } from '@playwright/test'
import { rememberTimeZone, SIGNED_IN, signIn } from './help'

test('the sample owner signs in', async ({ page }) => {
  await signIn(page, 'owner@modulyard.test', process.env.SAMPLE_PASSWORD!)
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  await rememberTimeZone(page)
  await page.context().storageState({ path: SIGNED_IN })
})

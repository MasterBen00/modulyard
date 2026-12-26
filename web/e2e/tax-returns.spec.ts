import { expect, test } from '@playwright/test'
import { change, create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('a tax return is worked out from the books', async ({ page }, info) => {
  await page.goto('/accounting/settings')
  await page.getByRole('button', { name: 'Add UK VAT return' }).click()
  await expect(page).toHaveURL(/accounting\.tax_form\//)
  const name = unique('uk')
  await change(page, 'accounting.tax_form', page.url().split('/').pop()!, { name })
  // A far away month, so a run of this test never stands in the way of another.
  const id = await create(page, 'accounting.tax_return', { formId: page.url().split('/').pop(), startsOn: '2098-01-01', endsOn: '2098-01-31' })
  await page.goto(`/r/accounting.tax_return/${id}`)
  await expect(page.getByRole('button', { name: 'Work out again' })).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/tax-return-${info.project.name}.png`, fullPage: true })
})

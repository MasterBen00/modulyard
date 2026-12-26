import { expect, test } from '@playwright/test'
import { noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('contacts come from another program, with one value for every row', async ({ page }, info) => {
  const name = unique('Moved')
  await page.goto('/move-in')
  await page.getByRole('radio', { name: /Another business suite/ }).check()
  await expect(page.getByText(/choose Supplier, then Download Template/)).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/move-in-${info.project.name}.png` })
  await page.getByRole('link', { name: 'Bring in customers' }).click()
  await page.locator('input[type=file]').setInputFiles({ name: 'Customer.csv', mimeType: 'text/csv', buffer: Buffer.from(`ID,Customer Name,Customer Type,Customer Group\n1,${name},Company,Retail\n`) })
  await expect(page.getByText('This file looks like one from another business suite.')).toBeVisible()
  await expect(page.getByLabel('Customer Name goes into')).toHaveValue('name')
  await page.getByLabel('Add a field').selectOption({ label: 'Job title' })
  await page.getByRole('textbox', { name: 'Job title' }).fill('From before')
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/move-match-${info.project.name}.png`, fullPage: true })
  await page.getByRole('button', { name: 'Import 1 rows' }).click()
  await expect(page.getByRole('heading', { name: '1 added' })).toBeVisible({ timeout: 20_000 })
  await page.getByRole('button', { name: 'Undo this import' }).click()
  await expect(page.getByRole('heading', { name: 'Import undone' })).toBeVisible()
})

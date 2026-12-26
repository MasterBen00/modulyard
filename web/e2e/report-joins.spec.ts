import { expect, test } from '@playwright/test'
import { SIGNED_IN, noSidewaysScroll } from './help'

test.use({ storageState: SIGNED_IN })

test('a report uses fields of the customer and works out a column', async ({ page }, info) => {
  await page.goto('/reports')
  await page.getByRole('link', { name: 'Build a report' }).first().click()
  await page.getByLabel('What is it about?').selectOption('sales.order')
  await page.getByRole('button', { name: 'Another amount' }).click()
  await page.getByRole('button', { name: 'Add a group' }).click()
  await page.getByLabel('Group 1', { exact: true }).selectOption('contactId>kind')
  await page.getByRole('button', { name: 'Work out a column' }).click()
  await page.getByLabel('Name of worked out column 1').fill('For one order')
  await page.getByLabel('Formula of worked out column 1').fill('a / b')
  await page.keyboard.press('Tab')
  await page.getByLabel('Kind of worked out column 1').selectOption('MONEY')
  await expect(page.getByRole('columnheader', { name: 'For one order' })).toBeVisible()
  await expect(page.getByRole('columnheader', { name: 'Kind (customer)' })).toBeVisible()
  await page.getByLabel('Also show').selectOption('FUNNEL')
  await expect(page.getByText(/% went on/).first()).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/joined-${info.project.name}.png`, fullPage: true })
  // The records behind a row open with a filter that can be read.
  await page.getByRole('cell').getByRole('link').first().click()
  await expect(page.getByText(/^Kind \(customer\) is /)).toBeVisible()
  await noSidewaysScroll(page)
})

import { expect, test } from '@playwright/test'
import { noSidewaysScroll, SIGNED_IN } from './help'

test.use({ storageState: SIGNED_IN })

test('a long form starts with what matters, and Save stays in reach', async ({ page }) => {
  await page.goto('/')
  await page.evaluate(() => localStorage.setItem('all-fields', 'no'))
  await page.goto('/r/catalogue.item/new')
  await expect(page.getByLabel('Name', { exact: false }).first()).toBeVisible()
  await expect(page.getByLabel('Description')).toHaveCount(0)
  await page.getByRole('button', { name: /^Show \d+ more fields$/ }).click()
  await page.getByLabel('Description').first().fill('Kept')
  await expect(page.getByRole('button', { name: 'Save', exact: true })).toBeInViewport()
  // What was typed stays when the rest is folded away again, and the choice is remembered.
  await page.getByRole('button', { name: 'Show only what matters first' }).click()
  await expect(page.getByLabel('Description').first()).toHaveValue('Kept')
  await noSidewaysScroll(page)
})

test('a list shows every column on a phone', async ({ page }, info) => {
  await page.goto('/r/sales.order')
  const total = page.getByRole('row').nth(1).getByRole('cell').last()
  await expect(total).toBeInViewport({ ratio: 1 })
  if (info.project.name === 'phone') await expect(page.getByRole('table')).toHaveCSS('display', 'block')
})

test('a report is found by a word', async ({ page }) => {
  await page.goto('/reports')
  await page.getByLabel('Search reports').fill('pipeline')
  await expect(page.getByRole('link', { name: /^Pipeline/ }).first()).toBeVisible()
  await page.getByLabel('Search reports').fill('no such report')
  await expect(page.getByRole('link', { name: 'Build your own' })).toBeVisible()
})

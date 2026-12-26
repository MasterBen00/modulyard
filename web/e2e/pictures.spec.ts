import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })
const PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==', 'base64')

test('an item gets a picture, and its timeline tells what happened', async ({ page }) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const name = unique('Lamp')
  const unit = await create(page, 'catalogue.unit', { name: unique('Piece'), symbol: 'pc' })
  const id = await create(page, 'catalogue.item', { name, kind: 'GOODS', state: 'ACTIVE', unitId: unit, salesPrice: '10' })
  await page.goto(`/r/catalogue.item/${id}`)
  await page.getByRole('region', { name: 'Picture' }).locator('input[type=file]').setInputFiles({ name: 'lamp.png', mimeType: 'image/png', buffer: PNG })
  await expect(page.getByRole('img', { name: `Picture of ${name}` })).toBeVisible()
  await page.getByRole('tab', { name: 'Timeline' }).click()
  await expect(page.getByRole('tabpanel')).toContainText('added a file')
  await noSidewaysScroll(page)
  await page.goto(`/r/catalogue.item?filters=${encodeURIComponent(JSON.stringify([{ field: 'name', operator: 'is', value: name }]))}`)
  await expect(page.getByRole('row', { name }).locator('img')).toBeVisible()
})

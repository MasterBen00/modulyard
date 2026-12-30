import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('a second website is made and opened', async ({ page }, info) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const name = unique('Second brand')
  const id = await create(page, 'website.other_site', { name, address: name.toLowerCase().replace(/\W+/g, '-'), shop: true })
  await page.goto(`/r/website.other_site/${id}`)
  await expect(page.locator('#content').getByRole('region', { name: 'Website', exact: true })).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/other-website-${info.project.name}.png`, fullPage: true })
})

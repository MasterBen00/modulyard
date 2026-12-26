import { expect, test, type Page } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

const small = (page: Page) => page.viewportSize()!.width < 1024
async function menu(page: Page) {
  if (small(page)) await page.getByRole('button', { name: 'Menu', exact: true }).click()
  return page.getByRole('navigation', { name: 'Main menu' })
}

test('the menu opens the module on screen and shows what was opened last', async ({ page }) => {
  await page.goto('/')
  const name = unique('Harbour Cafe')
  const id = await create(page, 'contacts.contact', { kind: 'ORGANISATION', name })
  await page.goto(`/r/contacts.contact/${id}`)
  await expect(page.getByRole('heading', { name })).toBeVisible()
  await page.goto('/r/sales.order')
  await expect(page.getByRole('heading', { name: 'Sales orders' })).toBeVisible()

  const side = await menu(page)
  await expect(side.getByText('Stock and supply', { exact: true })).toBeVisible()
  await expect(side.getByRole('link', { name: 'Sales orders' })).toHaveAttribute('aria-current', 'page')
  await side.getByRole('button', { name: 'Purchasing' }).click()
  await expect(side.getByRole('link', { name: 'Purchase orders' })).toBeVisible()
  await side.getByRole('button', { name: 'Recents' }).click()
  await side.getByRole('link', { name }).click()
  await expect(page).toHaveURL(new RegExp(`${id}$`))
  await noSidewaysScroll(page)
})

test('quick search opens from the menu', async ({ page }) => {
  await page.goto('/')
  await menu(page)
  await page.getByRole('button', { name: 'Quick search' }).click()
  await page.getByPlaceholder('Search records and pages').fill('Purchase orders')
  await page.getByRole('option', { name: /^Purchase orders/ }).first().click()
  await expect(page).toHaveURL(/\/r\/purchasing\.order$/)
})

test('the menu scrolls to the page on screen', async ({ page }) => {
  await page.goto('/r/projects.project')
  await expect((await menu(page)).getByRole('link', { name: 'Projects', exact: true })).toBeInViewport()
})

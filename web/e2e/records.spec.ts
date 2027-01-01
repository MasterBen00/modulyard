import { expect, test } from '@playwright/test'
import { noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })
const list = '/r/organisation.branch'

test('a branch is added, found, changed, discussed and archived', async ({ page }) => {
  const name = unique('Branch')
  await page.goto(list)
  await page.getByRole('link', { name: 'Add branch' }).click()
  await page.getByRole('button', { name: 'Save' }).click()
  await expect(page.getByText('Fill this in.')).toBeVisible()
  await page.getByRole('textbox', { name: 'Name' }).fill(name)
  await page.getByRole('button', { name: 'Save' }).click()
  await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible()
  await noSidewaysScroll(page)

  await page.getByLabel('Write a comment').fill('Ready to open')
  await page.getByRole('button', { name: 'Comment', exact: true }).click()
  await expect(page.getByRole('tabpanel').getByText('Ready to open')).toBeVisible()
  await page.getByRole('tab', { name: 'Tasks' }).click()
  const task = unique('Order signs')
  await page.getByLabel('Task', { exact: true }).fill(task)
  await page.getByRole('button', { name: 'Add task' }).click()
  await expect(page.getByText(task)).toBeVisible()
  await page.getByRole('tab', { name: 'Files' }).click()
  await page.locator('input[type=file]').setInputFiles({ name: 'plan.txt', mimeType: 'text/plain', buffer: Buffer.from('A plan') })
  await expect(page.getByRole('link', { name: 'plan.txt' })).toBeVisible()

  await page.getByRole('textbox', { name: 'Name' }).fill(`${name} North`)
  await page.keyboard.press('Control+s')
  await expect(page.getByRole('heading', { name: `${name} North`, level: 1 })).toBeVisible()
  await page.getByRole('tab', { name: 'History' }).click()
  await expect(page.getByRole('tabpanel').getByText(`${name} → ${name} North`)).toBeVisible()

  await page.goto(list)
  await page.getByRole('searchbox').fill(name)
  await expect(page.locator('tbody tr')).toHaveCount(1)
  await noSidewaysScroll(page)
  await page.locator('tbody').getByRole('link').click()
  await page.getByRole('button', { name: 'Archive', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Restore' })).toBeVisible()

  await page.goto('/')
  await page.getByLabel(`Finish ${task}`).check()
  await expect(page.getByText(task)).toHaveCount(0)
})

test('a file is imported, problems are explained, and it is undone', async ({ page }) => {
  const name = unique('Imported')
  await page.goto('/import/organisation.branch')
  await page.locator('input[type=file]').setInputFiles({ name: 'branches.csv', mimeType: 'text/csv', buffer: Buffer.from(`Name,Notes\n${name},x\n,y\n`) })
  await page.getByRole('button', { name: 'Import 2 rows' }).click()
  await expect(page.getByRole('heading', { name: '1 added' })).toBeVisible({ timeout: 20_000 })
  await expect(page.getByText('Row 3: Name: Fill this in.')).toBeVisible()
  await page.getByRole('button', { name: 'Undo this import' }).click()
  await expect(page.getByRole('heading', { name: 'Import undone' })).toBeVisible()
})

test('the same import file can be chosen again after a problem', async ({ page }) => {
  const file = { name: 'branches.csv', mimeType: 'text/csv', buffer: Buffer.from(`Name,Notes\n${unique('Again')},x\n`) }
  await page.route('**/api/imports/organisation.branch', (route) => route.abort(), { times: 1 })
  await page.goto('/import/organisation.branch')
  const input = page.locator('input[type=file]')
  await input.setInputFiles(file)
  await expect(page.getByRole('alert')).toContainText('cannot be reached')
  await expect(input).toHaveValue('')
  await input.setInputFiles(file)
  await expect(page.getByRole('heading', { name: 'Match the columns' })).toBeVisible()
})

test('a page with a wrong address still has one heading', async ({ page }) => {
  for (const path of ['/r/organisation.branch/00000000-0000-7000-8000-000000000000', '/r/nothing.here']) {
    await page.goto(path)
    await expect(page.getByRole('heading', { level: 1 })).toHaveCount(1)
  }
})

test('search opens a record with the keyboard', async ({ page }) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  await page.keyboard.press('Control+k')
  await page.getByPlaceholder('Search records and pages').fill('Branches')
  await expect(page.getByRole('option', { name: /Branches/ })).toBeVisible()
  await page.keyboard.press('Enter')
  await expect(page).toHaveURL(new RegExp(`${list}$`))
})

test('every settings page opens and fits the screen', async ({ page }) => {
  const problems: string[] = []
  page.on('pageerror', (e) => problems.push(e.message))
  // The app must work without asking any other website for icons or fonts.
  page.on('request', (r) => { if (/^https?:/.test(r.url()) && new URL(r.url()).origin !== new URL(page.url()).origin && page.url() !== 'about:blank') problems.push(r.url()) })
  for (const [path, title] of [['company', 'Company'], ['members', 'Members'], ['roles', 'Roles'], ['fields', 'Custom fields'], ['connections', 'Connections'], ['jobs', 'Background work'], ['api-keys', 'API keys'], ['account', 'Your account']] as const) {
    await page.goto(`/settings/${path}`)
    await expect(page.getByRole('heading', { name: title, level: 1 })).toBeVisible()
    await page.waitForLoadState('networkidle')
    await expect(page.getByRole('alert')).toHaveCount(0)
    await noSidewaysScroll(page)
  }
  expect(problems).toEqual([])
})

test('an unknown address shows a helpful page', async ({ page }) => {
  await page.goto('/no-such-page')
  await expect(page.getByRole('heading', { name: 'Page not found' })).toBeVisible()
})

test('an owner downloads all data of the company', async ({ page }) => {
  await page.goto('/settings/company')
  const waiting = page.waitForEvent('download', { timeout: 60_000 })
  await page.getByRole('button', { name: 'Download all data' }).click()
  expect((await waiting).suggestedFilename()).toBe('company data.zip')
  await noSidewaysScroll(page)
})

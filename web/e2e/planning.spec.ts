import { expect, test } from '@playwright/test'
import { dayAhead, create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('an invoice is set to come back every month', async ({ page }) => {
  await page.goto('/r/accounting.invoice')
  await page.getByRole('row').filter({ hasText: 'INV' }).first().getByRole('link').first().click()
  await page.getByRole('link', { name: 'Repeat this invoice' }).click()
  const name = unique('Rent')
  await page.getByLabel('Name (required)').fill(name)
  const day = dayAhead(40)
  await page.getByLabel('First time on (required)').fill(day)
  await page.getByRole('button', { name: /^(Save|Add)/ }).first().click()
  await expect(page.getByRole('heading', { name })).toBeVisible()
  await noSidewaysScroll(page)
})

test('a step of the month end is signed off', async ({ page }) => {
  await page.goto('/')
  const me = await page.evaluate(async () => ((await (await fetch('/api/auth/me')).json()) as { userId: string }).userId)
  const name = unique('Count the cash')
  const id = await create(page, 'accounting.close_step', { name, assigneeId: me, dueDay: 5, needed: false })
  await page.goto(`/r/accounting.close_step/${id}`)
  const month = page.getByRole('region', { name: /^Steps of/ }).first()
  await month.getByRole('button', { name: `Done: ${name}` }).click()
  await page.getByLabel('Note').fill('All there')
  await page.getByRole('button', { name: /^It is done for/ }).click()
  await expect(month).toContainText('All there')
  await expect(month).toContainText('1 of 1 done')
  await page.goto('/r/accounting.close_step')
  await noSidewaysScroll(page)
  await page.goto('/accounting/months')
  await expect(page.getByRole('region', { name: /^Steps of/ })).toBeVisible()
  await noSidewaysScroll(page)
  await page.request.post(`/api/records/accounting.close_step/${id}/archive`, { headers: { 'X-XSRF-TOKEN': decodeURIComponent((await page.context().cookies()).find((c) => c.name === 'XSRF-TOKEN')!.value) } })
})

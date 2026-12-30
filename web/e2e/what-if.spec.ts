import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, signIn, unique } from './help'

// Signs in by itself: opening a copy changes the company of the whole session, which the other tests share.

test('a copy is tried out, compared and removed', async ({ page, isMobile }) => {
  test.skip(isMobile, 'One copy at a time is enough')
  test.setTimeout(120_000)
  const name = unique('Try')
  await signIn(page, 'owner@modulyard.test', process.env.SAMPLE_PASSWORD!)
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  await page.goto('/settings/what-if')
  const real = await page.evaluate(async () => ((await (await fetch('/api/auth/me')).json()) as { company: { name: string } }).company.name)
  await page.getByRole('button', { name: 'Make a copy' }).click()
  await page.getByLabel('Name').fill(name)
  const created = page.waitForResponse(response =>
    new URL(response.url()).pathname === '/api/trials' && response.request().method() === 'POST', { timeout: 60_000 })
  await page.getByRole('button', { name: 'Make the copy' }).click()
  expect((await created).ok()).toBe(true)
  const row = page.getByRole('listitem').filter({ hasText: name })
  await expect(row).toBeVisible({ timeout: 60_000 })
  await row.getByRole('button', { name: 'Compare' }).click()
  await expect(page.getByRole('region', { name: 'Side by side' })).toContainText(/Every figure is the same|Difference/, { timeout: 30_000 })

  await row.getByRole('button', { name: 'Open' }).click()
  await expect(page.getByText('This is a copy to try things in.')).toBeVisible()
  // Not the alerts of the real company either.
  await page.getByRole('button', { name: /Alerts/ }).click()
  await expect(page.getByText('Nothing new')).toBeVisible()
  await page.keyboard.press('Escape')
  await create(page, 'organisation.branch', { name: `Branch of ${name}` })
  await noSidewaysScroll(page)
  await page.goto('/settings/what-if')
  await page.getByRole('button', { name: `Back to ${real}` }).first().click()
  await expect(page.getByText('This is a copy to try things in.')).toBeHidden()
  await page.goto('/r/organisation.branch')
  await expect(page.getByRole('heading', { name: 'Branches' })).toBeVisible()
  await expect(page.getByText(`Branch of ${name}`)).toBeHidden()

  await page.goto('/settings/what-if')
  await page.getByRole('button', { name: `Remove ${name}` }).click()
  await page.getByRole('button', { name: 'Remove it' }).click()
  await expect(row).toBeHidden({ timeout: 60_000 })
})

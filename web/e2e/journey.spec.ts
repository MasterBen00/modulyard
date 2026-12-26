import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN, actionTimeout: 15_000 })

test('a journey starts and shows where people are', async ({ page }, info) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const tag = unique('Walker')
  const email = `${tag.replace(' ', '').toLowerCase()}@example.test`
  await create(page, 'contacts.contact', { name: tag, kind: 'PERSON', email, tags: [tag] })
  await create(page, 'marketing.consent', { email, how: 'WRITTEN', wording: 'Yes, send me offers.', source: 'Shop' })
  const audience = await create(page, 'marketing.audience', { name: tag, kind: 'LIVE' })
  const saved = await page.evaluate(async ([id, value]) => {
    const token = decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '')
    return (await fetch(`/api/m/marketing/audiences/${id}/filters`, { method: 'PUT', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': token }, body: JSON.stringify({ filters: [{ field: 'tags', operator: 'is', value: [value], label: value }] }) })).status
  }, [audience, tag])
  expect(saved).toBeLessThan(300)
  const journey = await create(page, 'marketing.journey', { name: unique('New customers'), audienceId: audience, steps: [{ name: 'Give them time', kind: 'WAIT', days: 2 }, { name: 'Interested?', kind: 'IF', question: 'CLICKED', otherwise: 'Leave them' }, { name: 'Call them', kind: 'TELL', memberId: await page.evaluate(async () => (await (await fetch('/api/auth/me')).json()).userId as string) }, { name: 'Leave them', kind: 'END' }] })
  await page.goto(`/r/marketing.journey/${journey}`)
  await page.getByRole('button', { name: 'Start', exact: true }).click()
  await page.getByRole('dialog').getByRole('button').last().click()
  await expect(page.getByText('1 here now')).toBeVisible({ timeout: 40_000 })
  await expect(page.getByRole('region', { name: 'The way' }).getByText(tag)).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/journey-${info.project.name}.png`, fullPage: true })
  await page.getByRole('button', { name: 'Pause' }).click()
  await expect(page.getByRole('button', { name: 'Continue' })).toBeVisible()
  await page.goto('/r/marketing.journey/new')
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/journey-new-${info.project.name}.png`, fullPage: true })
})

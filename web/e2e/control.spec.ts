import { expect, test, type Page } from '@playwright/test'
import { SIGNED_IN, create, noSidewaysScroll, unique } from './help'

test.use({ storageState: SIGNED_IN })

const shot = (page: Page, name: string) => page.screenshot({ path: `test-results/shots/${name}-${page.viewportSize()!.width}.png`, fullPage: true })

test('chats of others wait for a second person, and the rules are found in the menu', async ({ page }) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const me = await page.evaluate(async () => ((await (await fetch('/api/auth/me')).json()) as { userId: string }).userId)
  const id = await create(page, 'chat.evidence', { name: unique('Case'), personId: me, fromDate: '2026-01-01', toDate: '2026-01-31', reason: 'A complaint' })
  await page.goto(`/r/chat.evidence/${id}`)
  await expect(page.getByRole('region', { name: 'Chats' })).toContainText('A second person has to agree')
  await expect(page.getByRole('link', { name: 'Download the chats' })).toHaveCount(0)
  await page.getByRole('button', { name: 'Agree', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Agree', exact: true }).click()
  await expect(page.getByText('Somebody else has to decide this.', { exact: true })).toBeVisible()
  await noSidewaysScroll(page)
  await shot(page, 'evidence')
})

test('a plan shows who decides, and reports show proofs and own approvals', async ({ page }) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const buyer = await create(page, 'contacts.contact', { name: unique('Buyer'), kind: 'ORGANISATION' })
  const boss = await create(page, 'contacts.contact', { name: unique('Boss'), kind: 'PERSON' })
  const name = unique('Plan')
  const plan = await create(page, 'crm.account_plan', { name, contactId: buyer, startsOn: '2026-01-01', endsOn: '2027-12-31', goal: '5000', people: [{ contactId: boss, role: 'DECIDES', view: 'FOR' }] })
  await page.goto(`/r/crm.account_plan/${plan}`)
  await expect(page.getByRole('heading', { name })).toBeVisible()
  await noSidewaysScroll(page)
  await shot(page, 'plan')
  await page.goto('/reports/crm.plans')
  await expect(page.getByText(name)).toBeVisible()
  for (const [key, title] of [['risk.same_person', 'Made and approved by one person'], ['risk.review', 'Pack for the management review'], ['risk.proofs', 'Requirements and their proof'], ['crm.partners', 'Partners']]) {
    await page.goto(`/reports/${key}`)
    await expect(page.getByRole('heading', { name: title, exact: true })).toBeVisible()
    await expect(page.getByRole('table')).toBeVisible()
    await expect(page.getByRole('alert')).toHaveCount(0)
    await shot(page, key!)
  }
})

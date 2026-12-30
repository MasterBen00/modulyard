import { expect, test } from '@playwright/test'
import { create, dayAhead, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('points of a customer are corrected and pay for a reward', async ({ page }, info) => {
  await page.goto('/')
  const reward = unique('Coffee')
  await create(page, 'pos.loyalty_reward', { name: reward, points: 15, open: true })
  const ann = await create(page, 'contacts.contact', { name: unique('Ann'), kind: 'PERSON', customer: true })
  await page.evaluate(async (id) => {
    const answer = await fetch(`/api/m/pos/points/${id}/correct`, { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') }, body: JSON.stringify({ points: 5, why: 'Welcome' }) })
    if (!answer.ok) throw new Error(await answer.text())
  }, ann)
  await page.goto(`/r/contacts.contact/${ann}`)
  const box = page.getByLabel('Loyalty', { exact: true })
  await expect(box.getByRole('button', { name: `Give ${reward}` })).toBeDisabled()
  await box.getByRole('button', { name: 'Correct the points' }).click()
  await page.getByLabel(/^Points to add/).fill('20')
  await page.getByRole('dialog').getByRole('button', { name: 'Save' }).click()
  await expect(page.getByRole('dialog')).toContainText('Say why')
  await page.getByLabel('Why').fill('Sorry for the wait')
  await page.getByRole('dialog').getByRole('button', { name: 'Save' }).click()
  await expect(box).toContainText('25')
  await box.getByRole('button', { name: `Give ${reward}` }).click()
  await expect(page.getByRole('dialog')).toContainText('10 are left')
  await page.getByRole('button', { name: 'Give it' }).click()
  await expect(box).toContainText('10')
  await box.getByText('History').click()
  await expect(box).toContainText('Sorry for the wait')
  await noSidewaysScroll(page)
  await box.screenshot({ path: `test-results/shots/loyalty-${info.project.name}.png` })
})

test('the room is drawn with the mouse and the keys', async ({ page }, info) => {
  await page.goto('/')
  const room = unique('Garden')
  const names = [unique('G1'), unique('G2'), unique('G3')]
  await create(page, 'pos.table', { name: unique('H1'), area: unique('Hall'), seats: 4, shape: 'ROUND' })
  for (const [i, shape] of ['ROUND', 'SQUARE', 'LONG'].entries()) await create(page, 'pos.table', { name: names[i], area: room, seats: 4, shape })
  await page.goto('/pos/floor')
  await page.getByRole('button', { name: room }).click()
  const unplaced = page.getByRole('region', { name: 'Not in the drawing' })
  for (const name of names) await unplaced.getByRole('button', { name, exact: true }).click()
  const table = page.getByRole('button', { name: `${names[2]}. Move it` })
  await table.focus()
  for (let i = 0; i < 5; i++) await page.keyboard.press('ArrowDown')
  if (info.project.name === 'desktop') {
    const first = page.getByRole('button', { name: `${names[0]}. Move it` })
    const before = (await first.boundingBox())!
    await page.mouse.move(before.x + 40, before.y + 40)
    await page.mouse.down()
    await page.mouse.move(before.x + 140, before.y + 240, { steps: 5 })
    await page.mouse.up()
    const after = (await first.boundingBox())!
    expect(Math.abs(after.x - before.x - 100)).toBeLessThan(4)
    expect(Math.abs(after.y - before.y - 200)).toBeLessThan(4)
  }
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/floor-${info.project.name}.png` })
  await page.getByRole('button', { name: 'Save' }).click()
  await expect(page.getByText('Drawing saved', { exact: true })).toBeVisible()
  await page.reload()
  await page.getByRole('button', { name: room }).click()
  await expect(table).toBeVisible()
})

test('an operator goes along with a rental', async ({ page }) => {
  await page.goto('/')
  const rate = await create(page, 'rental.rate', { name: unique('Day'), prices: [{ per: 'DAY', price: 100 }] })
  const item = await create(page, 'rental.item', { name: unique('Crane'), kind: 'COUNTED', rateId: rate, stock: 3 })
  const customer = await create(page, 'contacts.contact', { name: unique('Builder'), kind: 'PERSON', customer: true })
  const contract = await create(page, 'rental.contract', { contactId: customer, startDate: dayAhead(2), endDate: dayAhead(4), lines: [{ itemId: item, quantity: 1 }] })
  await page.goto(`/r/rental.contract/${contract}`)
  await page.getByRole('link', { name: 'Add an operator' }).click()
  await expect(page.getByLabel('Price of one hour')).toBeVisible()
  await noSidewaysScroll(page)
})

test('learners see their points', async ({ page }) => {
  await page.goto('/learning/settings')
  await page.getByLabel(/Learners collect points/).check()
  await page.getByRole('button', { name: 'Save' }).click()
  await expect(page.getByText('Saved', { exact: true })).toBeVisible()
  await page.goto('/learning/my')
  await expect(page.getByLabel('Points and badges')).toContainText('points')
  await page.screenshot({ path: `test-results/shots/badges-${test.info().project.name}.png` })
  await noSidewaysScroll(page)
})

import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('a machine says that it stopped', async ({ page }, info) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const name = unique('Press')
  const id = await create(page, 'manufacturing.work_centre', { name })
  const status = await page.evaluate(async (path) => {
    const token = decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)![1]!)
    return (await fetch(path, { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': token }, body: JSON.stringify({ signals: [{ state: 'STOPPED', why: 'material' }] }) })).status
  }, `/api/m/manufacturing/machines/${id}/signals`)
  expect(status).toBe(200)
  await page.goto('/manufacturing/machines')
  await expect(page.getByText(name)).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/machines-${info.project.name}.png`, fullPage: true })
})

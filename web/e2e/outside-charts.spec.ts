import { createServer } from 'node:http'
import { expect, test } from '@playwright/test'
import { noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('a saved report stands on another website', async ({ page, browser }, info) => {
  await page.goto('/reports')
  const name = unique('Kinds')
  const id = await page.evaluate(async (name) => {
    const body = { name, about: null, shared: false, version: 0, definition: { source: 'contacts.contact', by: [{ field: 'kind' }], measures: [{ how: 'COUNT' }], look: 'BAR' } }
    const answer = await fetch('/api/saved-reports', { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') }, body: JSON.stringify(body) })
    if (!answer.ok) throw new Error(await answer.text())
    return (await answer.json()).id as string
  }, name)
  await page.goto(`/reports/own/${id}`)
  await page.getByRole('button', { name: 'More', exact: false }).last().click()
  await page.getByRole('menuitem', { name: 'Show on other pages' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('button', { name: 'Make an address' }).click()
  const piece = dialog.getByText('<iframe')
  await expect(piece).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/chart-dialog-${info.project.name}.png` })
  const html = (await piece.textContent())!

  // Another website, and somebody who never signed in.
  const context = await browser.newContext({ storageState: { cookies: [], origins: [] }, viewport: page.viewportSize() })
  const other = await context.newPage()
  // A real server: browsers keep made-up pages away from this computer's own addresses.
  const site = createServer((_, answer) => answer.setHeader('Content-Type', 'text/html').end(`<!doctype html><meta name="viewport" content="width=device-width"><h1>Our news</h1>${html}`))
  await new Promise<void>((ready) => site.listen(0, '127.0.0.1', ready))
  await other.goto(`http://127.0.0.1:${(site.address() as { port: number }).port}/`)
  await expect(other.frameLocator('iframe').getByRole('heading', { name })).toBeVisible()
  await expect(other.frameLocator('iframe').getByText('Last updated')).toBeVisible()
  await other.screenshot({ path: `test-results/shots/chart-elsewhere-${info.project.name}.png` })
  await context.close()
  site.close()
  await dialog.getByRole('button', { name: 'Stop' }).click()
  await expect(piece).toBeHidden()
})

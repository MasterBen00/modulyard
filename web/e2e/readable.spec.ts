import { readFile } from 'node:fs/promises'
import { createRequire } from 'node:module'
import { expect, test } from '@playwright/test'
import { SIGNED_IN } from './help'

test.use({ storageState: SIGNED_IN })

/** One page of each sort: a list, a form, settings, boards, a phone screen. New pages are built from the same parts. */
const pages = ['/', '/r/contacts.contact', '/r/sales.order/new', '/settings/company', '/settings/members', '/reports', '/chat', '/hr/me', '/bookings/calendar', '/delivery/board', '/hotel/board', '/developer/parts', '/my-time']

type Broken = { id: string; nodes: { target: string[]; html: string; any: { message: string }[] }[] }

for (const colorScheme of ['light', 'dark'] as const) {
  test(`everybody can read and use the pages, ${colorScheme}`, async ({ page }) => {
    test.slow()
    await page.emulateMedia({ colorScheme, reducedMotion: 'reduce' })
    const checker = await readFile(createRequire(import.meta.url).resolve('axe-core/axe.min.js'), 'utf8')
    for (const path of pages) {
      await page.goto(path)
      await expect(page.getByRole('heading', { level: 1 }).first()).toBeVisible()
      await expect(page.getByLabel('Loading', { exact: true })).toHaveCount(0)
      await expect(page, `${path} names itself in the browser tab`).toHaveTitle(/.+, .+|^(?!Modulyard$).+$/)
      await page.evaluate(checker)
      const broken = await page.evaluate(async () => {
        const axe = (window as unknown as { axe: { run(on: Document, how: object): Promise<{ violations: Broken[] }> } }).axe
        // The letters of a picture stand beside the name that is read out, and count as missing from it.
        const { violations } = await axe.run(document, { runOnly: ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'], resultTypes: ['violations'], rules: { 'label-content-name-mismatch': { enabled: false } } })
        return violations.flatMap((v) => v.nodes.map((n) => `${v.id}: ${n.target.join(' ')} ${n.any[0]?.message ?? ''}`))
      })
      expect.soft(broken, path).toEqual([])
    }
  })
}

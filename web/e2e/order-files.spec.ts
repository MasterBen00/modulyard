import { expect, test } from '@playwright/test'
import { noSidewaysScroll, SIGNED_IN } from './help'

test.use({ storageState: SIGNED_IN })

test('a file from a buyer we do not know waits with its reason', async ({ page }, info) => {
  await page.goto('/sales/files')
  const them = String(Date.now())
  const file = `UNB+UNOC:3+${them}:14+4000001000012:14+260101:1000+7'UNH+1+ORDERS:D:96A:UN:EAN008'BGM+220+K1+9'DTM+137:20260101:102'NAD+BY+${them}::9'LIN+1++4006381333931:EN'QTY+21:10'UNS+S'UNT+7+1'UNZ+1+7'`
  await page.locator('input[type=file]').setInputFiles({ name: 'order.edi', mimeType: 'text/plain', buffer: Buffer.from(file) })
  await expect(page.getByText(`No partner has the number ${them}`).first()).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/order-files-${info.project.name}.png`, fullPage: true })
})

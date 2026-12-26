import { expect, test, type Page } from '@playwright/test'
import { noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })
test.setTimeout(90_000)

async function connectAi(page: Page) {
  await page.evaluate(async () => {
    const all = await (await fetch('/api/connections')).json()
    if (JSON.stringify(all.connections ?? all).includes('"fake-ai"') && (await (await fetch('/api/accounting/bill-reader')).json()).ready) return
    await fetch('/api/connections', { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') }, body: JSON.stringify({ connector: 'fake-ai', settings: { account: 'a', key: 'k', monthlyLimit: '5' } }) })
  })
}

/** The smallest PDF with one line of text. */
function pdf(line: string) {
  const text = `BT /F1 12 Tf 20 100 Td (${line.replace(/[()\\]/g, (c) => `\\${c}`)}) Tj ET`
  return Buffer.from(`%PDF-1.4
1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj
2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj
3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 6000 200]/Contents 4 0 R/Resources<</Font<</F1 5 0 R>>>>>>endobj
4 0 obj<</Length ${text.length}>>stream
${text}
endstream endobj
5 0 obj<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>endobj
trailer<</Root 1 0 R>>
%%EOF`)
}

test('a bill is read, checked and becomes a draft', async ({ page }, info) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  await connectAi(page)
  const name = unique('Ink')
  await page.goto('/accounting/read-bill')
  const read = { supplier: name, number: unique('B'), date: '2026-03-02', pricesIncludeTax: false, total: 35, lines: [{ description: 'Paper', quantity: 4, price: 5, amount: 20 }, { description: 'Ink', amount: 10 }] }
  await page.locator('input[type=file]').setInputFiles({ name: 'bill.pdf', mimeType: 'application/pdf', buffer: pdf(`use fill_bill ${JSON.stringify(read)}`) })
  const form = page.getByRole('form', { name: 'What was read' })
  await expect(form).toContainText('5.00 less than the total on the paper', { timeout: 30_000 })
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/read-bill-${info.project.name}.png`, fullPage: true })
  await form.getByRole('button', { name: 'Add this supplier' }).click()
  await expect(form.getByRole('combobox', { name: 'Supplier' })).toHaveValue(name)
  await form.getByLabel('Price of line 2').fill('15')
  await form.getByRole('button', { name: 'Make a draft bill' }).click()
  await expect(page).toHaveURL(/\/r\/accounting\.bill\/[0-9a-f-]{36}/)
  await page.getByRole('tab', { name: 'Files' }).click()
  await expect(page.getByText('bill.pdf')).toBeVisible()
  await expect(page.getByText('35.00').first()).toBeVisible()
})

test('a business card starts a lead', async ({ page }, info) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  await connectAi(page)
  await page.goto('/crm/card')
  const picture = await page.evaluate(() => {
    const c = document.createElement('canvas')
    c.width = 1800
    c.height = 400
    const g = c.getContext('2d')!
    g.fillStyle = 'white'
    g.fillRect(0, 0, c.width, c.height)
    g.fillStyle = 'black'
    g.font = '40px Arial'
    g.fillText('Harbour Trading', 60, 100)
    g.fillText('Ada Example', 60, 180)
    g.fillText('ada@harbour.test', 60, 260)
    return c.toDataURL('image/png').split(',')[1]!
  })
  await page.locator('input[type=file]').setInputFiles({ name: 'card.png', mimeType: 'image/png', buffer: Buffer.from(picture, 'base64') })
  const card = page.getByRole('region', { name: 'What the card says' })
  await expect(card).toBeVisible({ timeout: 30_000 })
  await expect(card).toContainText('Harbour Trading')
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/card-${info.project.name}.png`, fullPage: true })
  await card.getByRole('button', { name: 'Start a lead' }).click()
  await expect(page).toHaveURL(/\/r\/crm\.lead\/new/)
})

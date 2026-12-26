import { expect, test, type Page } from '@playwright/test'
import { SIGNED_IN, create, dayAhead, emailedLink, noSidewaysScroll, unique } from './help'

test.use({ storageState: SIGNED_IN })

const shot = (page: Page, name: string) => page.screenshot({ path: `test-results/shots/${name}-${page.viewportSize()!.width}.png`, fullPage: true })
const words = 'BT /F1 14 Tf 60 760 Td (Rental of the workshop) Tj 0 -30 Td (Both sides agree to a rent of 500 a month.) Tj ET 60 420 m 300 420 l S'
const pdf = `%PDF-1.4
1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj
2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj
3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]/Contents 4 0 R/Resources<</Font<</F1 5 0 R>>>>>>endobj
4 0 obj<</Length ${words.length}>>stream
${words}
endstream endobj
5 0 obj<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>endobj
trailer<</Root 1 0 R>>
%%EOF`

test('a signature is put on the page, opened with a code and sealed', async ({ page, browser }) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const folder = await create(page, 'documents.folder', { name: unique('Rentals') })
  const document = await page.evaluate(async ([folder, pdf]) => {
    const body = new FormData()
    body.append('file', new File([pdf!], 'Workshop.pdf', { type: 'application/pdf' }))
    const answer = await fetch(`/api/m/documents/folders/${folder}/files`, { method: 'POST', headers: { 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(window.document.cookie)?.[1] ?? '') }, body })
    if (!answer.ok) throw new Error(await answer.text())
    return (await answer.json()).id as string
  }, [folder, pdf])
  const email = `${unique('signer').replace(' ', '-')}@example.test`
  const id = await create(page, 'documents.signing', { name: unique('Workshop'), documentId: document, endsOn: dayAhead(9), signers: [{ name: 'Ann', email, code: 'blue-47' }] })
  await page.goto(`/r/documents.signing/${id}`)
  await page.getByRole('button', { name: 'Put fields on the pages' }).click()
  const dialog = page.getByRole('dialog')
  const sheet = dialog.getByRole('img', { name: 'Page 1' })
  await expect.poll(() => sheet.evaluate((i: HTMLImageElement) => i.naturalWidth)).toBeGreaterThan(100)
  await sheet.click({ position: { x: 90, y: 150 } })
  await dialog.getByRole('combobox', { name: 'What' }).selectOption('TEXT')
  await dialog.getByRole('button', { name: 'Add in the middle' }).click()
  await dialog.getByLabel('What to fill in').fill('Job title')
  await expect(dialog.getByRole('button', { name: 'Signature of Ann' })).toBeVisible()
  await shot(page, 'sign-fields')
  await dialog.getByRole('button', { name: 'Save fields' }).click()
  await expect(dialog).toHaveCount(0)
  await page.getByRole('button', { name: 'Send', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Send', exact: true }).click()
  await expect(page.getByRole('region', { name: 'Signatures' })).toContainText('with a code, 2 fields')

  const outside = await browser.newContext({ storageState: undefined, viewport: page.viewportSize() })
  const signer = await outside.newPage()
  await signer.goto(await emailedLink(email))
  await signer.getByRole('textbox', { name: 'Code' }).fill('wrong')
  await signer.getByRole('button', { name: 'Open' }).click()
  await expect(signer.getByText('This is not the right code.')).toBeVisible()
  await signer.getByRole('textbox', { name: 'Code' }).fill('blue-47')
  await signer.getByRole('button', { name: 'Open' }).click()
  await signer.getByLabel('Your full name').fill('Ann Example')
  await signer.getByLabel('Job title').fill('Head of the workshop')
  await signer.getByRole('img', { name: 'Sign here' }).scrollIntoViewIfNeeded()
  const pad = (await signer.getByRole('img', { name: 'Sign here' }).boundingBox())!
  await signer.mouse.move(pad.x + 30, pad.y + 90)
  await signer.mouse.down()
  for (const [x, y] of [[60, 40], [90, 100], [130, 50], [170, 95], [220, 60]]) await signer.mouse.move(pad.x + x!, pad.y + y!, { steps: 6 })
  await signer.mouse.up()
  await expect(signer.getByRole('button', { name: 'Clear' })).toBeVisible()
  await signer.getByLabel('I read this document').check()
  await noSidewaysScroll(signer)
  await shot(signer, 'sign-with-fields')
  await signer.getByRole('button', { name: 'Sign', exact: true }).click()
  await expect(signer.getByText('You signed as Ann Example')).toBeVisible()
  await expect(async () => {
    await signer.reload()
    await expect(signer.getByRole('link', { name: 'Signed copy with history' })).toBeVisible({ timeout: 1500 })
  }).toPass({ timeout: 30_000 })
  // This browser has no PDF viewer, so it downloads the preview as well.
  const waiting = signer.waitForEvent('download', (d) => d.url().endsWith('/sealed'))
  await signer.getByRole('link', { name: 'Signed copy with history' }).click()
  const file = await waiting
  expect(file.suggestedFilename()).toBe('Workshop signed.pdf')
  await file.saveAs(`test-results/shots/sealed-${page.viewportSize()!.width}.pdf`)
  await outside.close()
})

test('goods are bought for a customer order', async ({ page }) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const unit = await page.evaluate(async () => {
    const answer = await fetch('/api/records/catalogue.unit/find', { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') }, body: '{}' })
    return (await answer.json()).rows[0].id as string
  })
  const name = unique('Bench')
  const item = await create(page, 'catalogue.item', { name, kind: 'GOODS', state: 'ACTIVE', unitId: unit, salesPrice: 80 })
  const supplier = await create(page, 'contacts.contact', { name: unique('Bench maker'), kind: 'ORGANISATION', supplier: true })
  await create(page, 'purchasing.supplier_price', { contactId: supplier, itemId: item, price: 45 })
  const customer = await create(page, 'contacts.contact', { name: unique('School'), kind: 'ORGANISATION', customer: true })
  const order = await create(page, 'sales.order', { contactId: customer, lines: [{ itemId: item, quantity: 3, price: 80 }] })
  await page.goto(`/r/sales.order/${order}`)
  await page.getByRole('button', { name: 'Confirm order' }).click()
  const panel = page.getByRole('region', { name: 'Bought for this' })
  await panel.getByRole('button', { name: 'Buy what is missing' }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog).toContainText('missing')
  await shot(page, 'buy-missing')
  await dialog.getByRole('button', { name: 'Make draft orders' }).click()
  await expect(panel.getByRole('link', { name: /Draft order, Bench maker/ })).toBeVisible()
  await expect(panel.getByRole('button', { name: 'Buy what is missing' })).toHaveCount(0)
  await noSidewaysScroll(page)
  await shot(page, 'bought-for')
})

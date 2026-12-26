import { expect, test } from '@playwright/test'
import { create, emailedLink, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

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

test('a visitor picks a free time and calls it off', async ({ page, browser }, info) => {
  await page.goto('/r/crm.meeting_page')
  const me = await page.evaluate(async () => (await (await fetch('/api/auth/me')).json()).userId as string)
  const title = unique('Demo')
  const id = await create(page, 'crm.meeting_page', { name: title, title, kind: 'MEETING', who: 'ONE', minutes: 60, days: 'ALL', fromTime: '00:00', toTime: '23:59', people: [{ userId: me }] })
  await page.goto(`/r/crm.meeting_page/${id}`)
  const panel = page.getByRole('region', { name: 'Address of this page' })
  await expect(panel).toBeVisible()
  const address = await panel.getByRole('link', { name: 'Open the page' }).getAttribute('href')
  const visitor = await (await browser.newContext({ viewport: page.viewportSize() })).newPage()
  await visitor.goto(address!)
  await expect(visitor.getByRole('heading', { name: title })).toBeVisible()
  await visitor.screenshot({ path: `test-results/shots/meet-${info.project.name}.png`, fullPage: true })
  await noSidewaysScroll(visitor)
  await visitor.getByRole('group', { name: 'Day' }).getByRole('button').nth(info.project.name === 'phone' ? 4 : 3).click()
  await visitor.getByRole('group', { name: 'Time' }).getByRole('button').nth(5).click()
  await visitor.getByLabel('Your name').fill('Vera Visitor')
  const email = `${unique('vera').replace(/\s/g, '')}@example.test`
  await visitor.getByLabel('Email').fill(email)
  await visitor.getByRole('button', { name: 'Agree on this time' }).click()
  await expect(visitor.getByRole('status')).toContainText('We sent you an email')
  await visitor.screenshot({ path: `test-results/shots/meet-made-${info.project.name}.png`, fullPage: true })
  await visitor.goto(await emailedLink(email))
  await expect(visitor.getByRole('heading', { name: title })).toBeVisible()
  await visitor.screenshot({ path: `test-results/shots/meeting-${info.project.name}.png`, fullPage: true })
  await visitor.getByRole('button', { name: 'Call it off' }).click()
  await visitor.getByRole('button', { name: 'Yes, call it off' }).click()
  await expect(visitor.getByText('This meeting was called off.')).toBeVisible()
})

test('parts of a page are blacked out in a copy', async ({ page }, info) => {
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
  await page.goto(`/r/documents.document/${document}`)
  await page.getByRole('button', { name: 'Black out parts' }).click()
  const dialog = page.getByRole('dialog')
  const sheet = dialog.getByRole('img', { name: 'Page 1' })
  await expect.poll(() => sheet.evaluate((i: HTMLImageElement) => i.naturalWidth)).toBeGreaterThan(100)
  await expect(dialog.getByRole('button', { name: 'Make the copy' })).toBeDisabled()
  await sheet.scrollIntoViewIfNeeded()
  const box = (await sheet.boundingBox())!
  await page.mouse.move(box.x + box.width * 0.08, box.y + box.height * 0.1)
  await page.mouse.down()
  await page.mouse.move(box.x + box.width * 0.6, box.y + box.height * 0.14, { steps: 5 })
  await page.mouse.up()
  await expect(dialog.getByText('One part marked')).toBeVisible()
  await page.screenshot({ path: `test-results/shots/black-${info.project.name}.png` })
  await dialog.getByRole('button', { name: 'Make the copy' }).click()
  await expect(page.getByText('Workshop blacked out.pdf').first()).toBeVisible()
  await noSidewaysScroll(page)
})

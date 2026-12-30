import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('the words in a photo are found, and details are suggested', async ({ page }, info) => {
  test.setTimeout(90_000)
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const folder = await create(page, 'documents.folder', { name: unique('Post') })
  // Real words, as those are what a reader of photos knows.
  const pick = () => ['Garden', 'Bridge', 'Station', 'Market', 'Castle', 'Forest', 'Window', 'Winter', 'Summer', 'Silver', 'Orange', 'Travel'][Math.floor(Math.random() * 12)]
  const word = `${pick()} ${pick()}`
  // Drawn here, so there is a real picture to read.
  const id = await page.evaluate(async ({ folder, word }) => {
    const c = document.createElement('canvas')
    c.width = 1400
    c.height = 700
    const g = c.getContext('2d')!
    g.fillStyle = 'white'
    g.fillRect(0, 0, c.width, c.height)
    g.fillStyle = 'black'
    g.font = '48px Arial'
    ;[`Lease of ${word} hall`, 'Between Bright Studio and the city', 'The lease ends on 28 February 2031'].forEach((t, i) => g.fillText(t, 80, 140 + i * 110))
    const blob = await new Promise<Blob>((done) => c.toBlob((b) => done(b!), 'image/png'))
    const form = new FormData()
    form.append('file', blob, 'IMG_0001.png')
    const answer = await fetch(`/api/m/documents/folders/${folder}/files`, { method: 'POST', body: form, headers: { 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') } })
    return (await answer.json()).id as string
  }, { folder, word })
  await page.goto(`/r/documents.document/${id}`)
  await expect(page.getByRole('region', { name: 'File versions' })).toBeVisible()
  await expect.poll(async () => (await (await page.request.get(`/api/m/documents/${id}`)).json()).versions[0].textState, { timeout: 60_000 }).toBe('READY')
  const version = (await (await page.request.get(`/api/m/documents/${id}`)).json()).versions[0].id
  const { text } = await (await page.request.get(`/api/m/documents/versions/${version}/text`)).json()
  expect(text).toContain(word)
  expect(text).toContain('28 February 2031')
  await page.reload()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/scan-${info.project.name}.png`, fullPage: true })
})

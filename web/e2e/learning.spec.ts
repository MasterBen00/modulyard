import { expect, test, type Page } from '@playwright/test'
import { dayAhead, create, emailedLink, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })
const NOBODY = { cookies: [], origins: [] }

/** Calls the API as the person who is signed in, for things a test needs but does not test. */
const ask = (page: Page, method: string, path: string, body?: object) => page.evaluate(async ([method, path, body]) => {
  const answer = await fetch(path, { method, headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') }, body: body ? JSON.stringify(body) : undefined })
  const text = await answer.text()
  if (!answer.ok) throw new Error(`${path}: ${text}`)
  return text ? JSON.parse(text) : null
}, [method, path, body] as const)

const lesson = (kind: string, title: string, more: object = {}) => ({ key: crypto.randomUUID(), kind, title, required: true, blocks: [{ type: 'TEXT', text: `About ${title}` }], ...more })
async function course(page: Page, name: string, lessons: object[], more: object = {}) {
  const id = await create(page, 'learning.course', { name, ...more })
  const { saved } = await ask(page, 'PUT', `/api/m/learning/courses/${id}`, { saved: 1, content: { inOrder: false, certificate: true, validMonths: 12, sections: [{ key: crypto.randomUUID(), title: 'All of it', lessons }] } })
  await ask(page, 'POST', `/api/m/learning/courses/${id}/publish`, { saved })
  return id
}
const enrolMe = async (page: Page, id: string) => ask(page, 'POST', `/api/m/learning/courses/${id}/enrol`, { how: 'PERSON', users: [(await ask(page, 'GET', '/api/auth/start')).me.userId] })

test('a trainer writes a course, and a learner passes it, also when the connection is lost', async ({ page, context, browser }) => {
  test.setTimeout(180_000)
  const name = unique('Fire safety')
  await page.goto('/')
  const main = page.getByRole('main')
  const bank = await create(page, 'learning.bank', { name: `${name} questions` })
  await create(page, 'learning.question', { bankId: bank, kind: 'ONE', name: 'What do you do first?', points: 1, explanation: 'Zebra: people come first.', choices: [{ choice: 'Warn everybody', correct: true }, { choice: 'Fetch your bag', correct: false }] })
  await create(page, 'learning.question', { bankId: bank, kind: 'SHORT', name: 'Which number do you call?', points: 1, accepted: '999-zebra' })

  // Writing it
  const id = await create(page, 'learning.course', { name })
  await page.goto(`/r/learning.course/${id}`)
  await main.getByRole('link', { name: 'Lessons and rules' }).click()
  await main.getByRole('button', { name: 'Add a section' }).click()
  await main.getByLabel('Title of section 1').fill('Learn')
  await main.getByRole('button', { name: 'Add a lesson to section 1' }).click()
  await page.getByRole('menuitem', { name: 'Page' }).click()
  await main.getByLabel('Title', { exact: false }).last().fill('Ways out')
  await main.getByRole('button', { name: 'Add a block' }).click()
  await page.getByRole('menuitem', { name: 'Text' }).click()
  await main.getByLabel('Text of block 1').fill('## Know the way\n\nTake the **stairs**, <b>never</b> the lift.')
  await main.getByRole('button', { name: 'Add a lesson to section 1' }).click()
  await page.getByRole('menuitem', { name: 'Quiz' }).click()
  await main.getByLabel('Title', { exact: false }).last().fill('What do you know?')
  await main.getByRole('combobox', { name: 'Question bank 1' }).fill(name)
  await page.getByRole('option', { name: `${name} questions` }).click()
  await main.getByLabel('Minutes', { exact: true }).fill('10')
  await main.getByLabel('Lessons open one after the other').check()
  await main.getByLabel('Give a certificate').check()
  await noSidewaysScroll(page)
  await main.getByRole('button', { name: 'Publish' }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Publish' }).click()
  await expect(page.getByText('Version 1 is published', { exact: true })).toBeVisible()

  // Adding a person, in the dialog
  await page.goto(`/r/learning.course/${id}`)
  await main.getByRole('button', { name: 'Add people' }).click()
  const dialog = page.getByRole('dialog')
  const { me } = await ask(page, 'GET', '/api/auth/start')
  await dialog.getByRole('combobox', { name: 'Person' }).fill(me.name)
  await page.getByRole('option').filter({ hasText: me.name }).first().click()
  await dialog.getByRole('button', { name: 'Add', exact: true }).click()
  await expect(page.getByText('1 person added', { exact: true })).toBeVisible()

  // Learning
  await page.goto('/learning/my')
  await noSidewaysScroll(page)
  await main.getByRole('link', { name: `Start ${name}` }).click()
  await expect(main.getByRole('heading', { name: 'Ways out' })).toBeVisible()
  await expect(main.getByText('Take the stairs, <b>never</b> the lift.')).toBeVisible()
  await main.getByRole('button', { name: 'Done, go on' }).click()
  await expect(main.getByRole('heading', { name: 'What do you know?' })).toBeVisible()

  const seen: string[] = []
  page.on('response', async (r) => { if (r.url().includes('/api/m/learning/my')) seen.push(await r.text().catch(() => '')) })
  await main.getByRole('button', { name: 'Start the quiz' }).click()
  await expect(main.getByText('Question 2 of 2')).toBeVisible()
  await noSidewaysScroll(page)
  await main.getByLabel('Warn everybody').check()
  await expect(main.getByText('Answers saved')).toBeVisible()
  await context.setOffline(true)
  await main.getByLabel(/^Answer to question/).fill('999-ZEBRA')
  await expect(main.getByText('Not saved yet, trying again')).toBeVisible({ timeout: 25_000 })
  await context.setOffline(false)
  await expect(main.getByText('Answers saved')).toBeVisible({ timeout: 20_000 })
  await page.reload()
  await expect(main.getByLabel('Warn everybody')).toBeChecked()
  await expect(main.getByLabel(/^Answer to question/)).toHaveValue('999-ZEBRA')
  // Neither the page nor what the server sent says what is right.
  expect(seen.join('')).toContain('Warn everybody')
  for (const text of [seen.join(''), await page.content()]) { expect(text).not.toContain('Zebra: people'); expect(text).not.toContain('999-zebra'); expect(text).not.toMatch(/"(correct|accepted|right|explanation)"/) }
  await main.getByRole('button', { name: 'Submit answers' }).click()
  await dialog.getByRole('button', { name: 'Submit', exact: true }).click()
  await expect(main.getByText('Passed with 100%')).toBeVisible()
  await expect(main.getByText('Zebra: people come first.')).toBeVisible()
  await noSidewaysScroll(page)
  await main.getByRole('button', { name: 'Back to the lesson' }).click()
  await main.getByRole('link', { name: 'Back to the course' }).click()
  await expect(main.getByText(/^Finished on .* 100%/)).toBeVisible()
  await main.getByText('5 of 5').check({ force: true })
  await main.getByLabel('What was good, and what could be better?').fill('Clear')
  await main.getByRole('button', { name: 'Send', exact: true }).click()
  await expect(page.getByText('Thank you', { exact: true })).toBeVisible()

  // The certificate, and its check page for everybody
  const pdf = await page.request.get((await main.getByRole('link', { name: 'Certificate' }).getAttribute('href'))!)
  expect(pdf.headers()['content-type']).toContain('application/pdf')
  const found = await ask(page, 'POST', '/api/records/learning.certificate/find', { filters: [{ field: 'courseId', operator: 'is', value: id }] })
  await page.goto(`/r/learning.certificate/${found.rows[0].id}`)
  const address = new URL(await main.getByLabel('Address to check it').inputValue()).pathname
  const visitor = await (await browser.newContext({ storageState: NOBODY })).newPage()
  await visitor.goto(address)
  await expect(visitor.getByRole('region', { name: 'Certificate' })).toContainText('Valid')
  await expect(visitor.getByText(name)).toBeVisible()
  await noSidewaysScroll(visitor)
  await visitor.getByLabel('Check code').fill('AAAA-BBBB-CCCC-DDDD')
  await visitor.getByRole('button', { name: 'Check' }).click()
  await expect(visitor.getByText('There is no certificate with this code')).toBeVisible()
})

test('somebody registers on the public page, hands in work, and a trainer marks it', async ({ page, browser }) => {
  test.setTimeout(180_000)
  const name = unique('Open course')
  const email = `${unique('learner').replace(' ', '')}@example.test`
  await page.goto('/')
  await course(page, name, [lesson('ASSIGNMENT', 'Your plan', { task: { most: '10', pass: '6', files: true } })], { publicJoin: true })
  const { values, page: address } = await ask(page, 'GET', '/api/m/learning/settings')
  expect(values.pageOn).toBe(true)

  const their = await (await browser.newContext({ storageState: NOBODY })).newPage()
  await their.goto(new URL(address).pathname)
  await expect(their.locator('meta[name=robots]')).toHaveAttribute('content', 'noindex')
  await noSidewaysScroll(their)
  await their.getByRole('button', { name: 'Register' }).click()
  await expect(their.getByRole('alert').first()).toBeVisible()
  await their.getByRole('radio', { name }).check()
  await their.getByLabel('Your name').fill('Tania Akter')
  await their.getByLabel('Email').fill(email)
  await their.getByRole('button', { name: 'Register' }).click()
  await expect(their.getByText('Look in your mailbox')).toBeVisible()
  await their.goto(new URL(await emailedLink(email)).pathname)
  await their.getByRole('button', { name: 'Confirm and start' }).click()
  await expect(their.getByRole('heading', { name })).toBeVisible()
  await expect(their.getByText('Still needed to finish')).toBeVisible()
  await noSidewaysScroll(their)
  const own = new URL(their.url()).pathname
  await their.getByRole('link', { name: 'Start', exact: true }).click()
  await their.getByLabel('Your answer').fill('Here is my plan.')
  await their.locator('input[type=file]').setInputFiles({ name: 'plan.txt', mimeType: 'text/plain', buffer: Buffer.from('All of the plan') })
  await expect(their.getByText('plan.txt')).toBeVisible()
  await their.getByRole('button', { name: 'Hand in' }).click()
  await expect(their.getByText('Waits for marking')).toBeVisible()

  await page.goto('/learning/marking')
  await noSidewaysScroll(page)
  const main = page.getByRole('main')
  await main.getByRole('listitem').filter({ hasText: name }).getByRole('link', { name: 'Mark Your plan of Tania Akter' }).click()
  await expect(main.getByText('Here is my plan.')).toBeVisible()
  const file = await page.request.get((await main.getByRole('link', { name: 'plan.txt' }).getAttribute('href'))!)
  expect(await file.text()).toBe('All of the plan')
  await main.getByRole('button', { name: 'Save and tell the learner' }).click()
  await expect(main.locator('[aria-invalid=true]')).toBeVisible()
  await main.getByLabel('Points of 10').fill('8.5')
  await main.getByLabel('Feedback').fill('Good and short.')
  await main.getByRole('button', { name: 'Save and tell the learner' }).click()
  await expect(page.getByText('Marked. The learner gets an email.', { exact: true })).toBeVisible()

  await their.goto(own)
  await expect(their.getByText(/^Finished on/)).toBeVisible()
  // The link shows only their own courses, and nothing of the app.
  await their.goto(own.replace(/\/[^/]+$/, ''))
  await expect(their.getByRole('heading', { name: 'My courses' })).toBeVisible()
  await expect(their.getByRole('main').getByRole('link', { name, exact: true })).toBeVisible()
  await expect(their.getByRole('navigation')).toHaveCount(0)
  await their.goto('/open/learning/not-a-real-link')
  await expect(their.getByText('This page is not available')).toBeVisible()
})

test('a video of our own plays, and a session has places and attendance', async ({ page }) => {
  test.setTimeout(120_000)
  const name = unique('Practice')
  await page.goto('/')
  const main = page.getByRole('main')
  const id = await course(page, name, [lesson('PAGE', 'Watch this'), lesson('SESSION', 'Practice day')])
  // A real video, made by the browser itself
  const video = await page.evaluate(async () => {
    const canvas = document.createElement('canvas')
    const paint = canvas.getContext('2d')!
    const recorder = new MediaRecorder(canvas.captureStream(20), { mimeType: 'video/webm' })
    const parts: Blob[] = []
    recorder.ondataavailable = (e) => parts.push(e.data)
    const over = new Promise((done) => (recorder.onstop = done))
    recorder.start()
    for (let i = 0; i < 20; i++) { paint.fillStyle = `hsl(${i * 18} 80% 50%)`; paint.fillRect(0, 0, 300, 150); await new Promise((r) => setTimeout(r, 50)) }
    recorder.stop()
    await over
    return [...new Uint8Array(await new Blob(parts).arrayBuffer())]
  })
  await page.goto(`/learning/courses/${id}`)
  await main.getByRole('button', { name: 'Add a block' }).click()
  await page.getByRole('menuitem', { name: 'Video' }).click()
  await main.locator('input[type=file][accept*=".webm"]').setInputFiles({ name: 'lift.webm', mimeType: 'video/webm', buffer: Buffer.from(video) })
  await expect(main.getByText('lift.webm')).toBeVisible()
  await main.getByRole('button', { name: 'Publish' }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Publish' }).click()
  await expect(page.getByText('Version 2 is published', { exact: true })).toBeVisible()
  await enrolMe(page, id)

  await page.goto(`/r/learning.course/${id}`)
  await main.getByRole('button', { name: 'Plan a session' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('button', { name: 'Plan', exact: true }).click()
  await expect(dialog.locator('[aria-invalid=true]').first()).toBeVisible()
  await dialog.getByLabel('Date').fill(dayAhead(5))
  await dialog.getByLabel('Places').fill('1')
  await dialog.getByLabel('Where').fill('Room 7')
  await dialog.getByRole('button', { name: 'Plan', exact: true }).click()
  await expect(main.getByText('0 of 1')).toBeVisible()

  await page.goto('/learning/my')
  await main.getByRole('link', { name: `Start ${name}` }).click()
  const player = main.locator('video')
  await expect.poll(() => player.evaluate((v: HTMLVideoElement) => v.readyState)).toBeGreaterThan(0)
  const part = await page.request.get((await player.getAttribute('src'))!, { headers: { Range: 'bytes=0-9' } })
  expect([part.status(), (await part.body()).length]).toEqual([206, 10])
  await main.getByRole('button', { name: 'Done, go on' }).click()
  await main.getByRole('button', { name: /^Choose / }).click()
  await expect(main.getByText('You have a place', { exact: true })).toBeVisible()
  await noSidewaysScroll(page)

  await page.goto(`/r/learning.course/${id}`)
  await main.getByRole('region', { name: 'Sessions to come' }).getByRole('listitem').getByRole('link').click()
  const people = main.getByRole('region', { name: 'People' })
  await expect(people).toContainText('1 of 1 places')
  await expect(people).toContainText('Say who came on the day itself.')
  await noSidewaysScroll(page)
})

test('some weeks after the end a learner says whether it helped', async ({ page }) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const id = await course(page, unique('Knots'), [lesson('PAGE', 'Read')])
  await enrolMe(page, id)
  // The question comes weeks later, so the answer of the server is filled in here.
  await page.route(/\/api\/m\/learning\/my\/[0-9a-f-]{36}$/, async (route) => {
    const answer = await route.fetch()
    await route.fulfill({ response: answer, json: { ...(await answer.json()), later: { stars: null, text: null } } })
  })
  let sent: unknown
  await page.route(/\/later$/, async (route) => { sent = route.request().postDataJSON(); await route.fulfill({ status: 204 }) })
  const mine = (await ask(page, 'GET', '/api/m/learning/my')) as unknown
  const enrolment = /"(?:id|enrolment)":"([0-9a-f-]{36})"/.exec(JSON.stringify(mine))![1]
  await page.goto(`/learning/my/${enrolment}`)
  const form = page.locator('form').filter({ hasText: 'Does this course help you in your work?' })
  await form.getByText('4 of 5').check({ force: true })
  await form.getByLabel('What do you use, and what was missing?').fill('The bowline')
  await form.getByRole('button', { name: 'Send', exact: true }).click()
  await expect(page.getByText('Thank you', { exact: true })).toBeVisible()
  expect(sent).toEqual({ stars: 4, text: 'The bowline' })
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/later-${page.viewportSize()!.width}.png`, fullPage: true })
})

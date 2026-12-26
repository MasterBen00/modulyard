import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('captions can be read along, and questions are drafted from them', async ({ page }, info) => {
  const name = unique('Ladders')
  await page.goto('/')
  const main = page.getByRole('main')
  const course = await create(page, 'learning.course', { name })
  const bank = await create(page, 'learning.bank', { name: `${name} questions` })
  await page.goto(`/r/learning.course/${course}`)
  await main.getByRole('link', { name: 'Lessons and rules' }).click()
  await main.getByRole('button', { name: 'Add a section' }).click()
  await main.getByLabel('Title of section 1').fill('Learn')
  await main.getByRole('button', { name: 'Add a lesson to section 1' }).click()
  await page.getByRole('menuitem', { name: 'Page' }).click()
  await main.getByLabel('Title', { exact: false }).last().fill('Safe steps')
  await main.getByRole('button', { name: 'Add a block' }).click()
  await page.getByRole('menuitem', { name: 'Video' }).click()
  // Only the start of a film: enough to be taken for one.
  const film = Buffer.concat([Buffer.from([0, 0, 0, 24]), Buffer.from('ftypmp42'), Buffer.alloc(500)])
  await main.locator('input[type=file][accept*=mp4]').setInputFiles({ name: 'ladder.mp4', mimeType: 'video/mp4', buffer: film })
  await expect(main.getByText('ladder.mp4')).toBeVisible()
  await main.locator('input[type=file][accept*=vtt]').setInputFiles({ name: 'bad.vtt', mimeType: 'text/vtt', buffer: Buffer.from('nothing') })
  await expect(main.getByText('There are no captions in this file.')).toBeVisible()
  const draft = { questions: [{ question: 'Who holds the ladder?', choices: [{ text: 'A second person', right: true }, { text: 'Nobody', right: false }], explanation: 'It can slip.' }] }
  const captions = `WEBVTT\n\n00:01.000 --> 00:04.000\nCheck the feet of the ladder.\n\n00:05.000 --> 00:09.000\nA second person holds it.\n\n01:05.000 --> 01:09.000\nuse give_questions ${JSON.stringify(draft)}`
  await main.locator('input[type=file][accept*=vtt]').setInputFiles({ name: 'ladder.vtt', mimeType: 'text/vtt', buffer: Buffer.from(captions) })
  await main.getByText('3 captions, to correct').click()
  await main.getByLabel('Caption at 0:05').fill('A colleague holds it.')
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/captions-edit-${info.project.name}.png`, fullPage: true })
  await main.getByRole('button', { name: 'Publish' }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Publish' }).click()
  await expect(page.getByText('Version 1 is published', { exact: true })).toBeVisible()

  await page.evaluate(async (course) => {
    const me = (await (await fetch('/api/auth/start')).json()).me.userId
    await fetch(`/api/m/learning/courses/${course}/enrol`, { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') }, body: JSON.stringify({ how: 'PERSON', users: [me] }) })
  }, course)
  await page.goto('/learning/my')
  await page.getByRole('link', { name }).first().click()
  await page.getByRole('navigation', { name: 'Lessons' }).getByRole('link', { name: 'Safe steps' }).click()
  // Only with the keyboard.
  const said = page.getByText('Read what is said')
  await said.focus()
  await page.keyboard.press('Enter')
  await page.keyboard.press('Tab')
  await page.keyboard.type('colleague')
  await expect(page.getByRole('button', { name: /Check the feet/ })).toHaveCount(0)
  await page.keyboard.press('Tab')
  await expect(page.getByRole('button', { name: /A colleague holds it/ })).toBeFocused()
  await page.keyboard.press('Enter')
  expect(await page.locator('video').evaluate((v: HTMLVideoElement) => v.textTracks[0]?.cues?.length)).toBe(3)
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/captions-read-${info.project.name}.png`, fullPage: true })

  await page.goto(`/r/learning.bank/${bank}`)
  const drafting = main.getByRole('button', { name: 'Draft from a course' })
  await expect(main.getByRole('button', { name: 'Add a question' }).or(main.getByRole('link', { name: 'Add a question' }))).toBeVisible()
  // Needs the practice AI service, which another test connects.
  if (!(await drafting.waitFor({ timeout: 3000 }).then(() => true, () => false))) return
  await drafting.click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('combobox', { name: 'Course' }).fill(name)
  await page.getByRole('option', { name }).first().click()
  await dialog.getByRole('button', { name: 'Write drafts' }).click()
  await expect(dialog.getByLabel('Question 1', { exact: true })).toHaveValue('Who holds the ladder?')
  await expect(dialog.getByRole('button', { name: 'Add 0 questions' })).toBeDisabled()
  await dialog.getByLabel('Question 1', { exact: true }).fill('Who must hold the ladder?')
  await dialog.getByLabel('Add question 1').check()
  await page.screenshot({ path: `test-results/shots/drafts-${info.project.name}.png` })
  await dialog.getByRole('button', { name: 'Add one question' }).click()
  await expect(main.getByRole('link', { name: 'Who must hold the ladder?' })).toBeVisible()
})

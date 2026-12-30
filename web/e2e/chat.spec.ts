import { expect, test, type Browser, type Page } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, signIn, unique } from './help'

test.use({ storageState: SIGNED_IN, permissions: ['microphone', 'clipboard-read', 'clipboard-write'], launchOptions: { args: ['--use-fake-ui-for-media-stream', '--use-fake-device-for-media-stream'] } })

/** One of the invented colleagues, in a browser of their own. */
async function colleague(browser: Browser, name: 'olivia.hart' | 'tom.reed') {
  const page = await (await browser.newContext({ storageState: { cookies: [], origins: [] } })).newPage()
  await signIn(page, `${name}@modulyard.test`, process.env.SAMPLE_PASSWORD!)
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  return page
}
const row = (page: Page, text: string) => page.getByRole('article').filter({ hasText: text })
async function say(page: Page, text: string, box = /^(Message|Write a note)/) {
  await page.getByRole('combobox', { name: box }).fill(text)
  await page.keyboard.press('Enter')
  await expect(row(page, text.replaceAll('*', ''))).toBeVisible()
}
async function channel(page: Page, name: string, kind: 'Public' | 'Private', people: string[] = []) {
  await page.goto('/chat')
  await page.getByRole('button', { name: 'New chat and more' }).click()
  await page.getByRole('menuitem', { name: 'New channel' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('radio', { name: kind }).check()
  await dialog.getByLabel('Name (required)').fill(name)
  for (const person of people) {
    await dialog.getByLabel('Add people').fill(person)
    await dialog.getByRole('option', { name: person }).click()
  }
  await dialog.getByRole('button', { name: 'Start channel' }).click()
  await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible()
  return page.url().split('/').pop()!
}
async function menu(page: Page, text: string, item: string) {
  await row(page, text).hover()
  await row(page, text).getByRole('button', { name: 'More for this message' }).click()
  await page.getByRole('menuitem', { name: item }).click()
}

test('two people talk, live and in a thread', async ({ page, browser }) => {
  const name = unique('talk')
  const id = await channel(page, name, 'Private', ['Olivia Hart'])
  const olivia = await colleague(browser, 'olivia.hart')
  await olivia.goto(`/chat/${id}`)
  await expect(olivia.getByRole('heading', { name, level: 1 })).toBeVisible()
  await say(page, 'Hello *Olivia*, <b>see</b> https://example.test/a')
  const heard = row(olivia, 'Hello Olivia')
  await expect(heard.locator('strong')).toHaveText('Olivia')
  await expect(heard).toContainText('<b>see</b>')
  await expect(heard.getByRole('link', { name: 'https://example.test/a' })).toHaveAttribute('rel', /noopener/)

  // The notice is sent again only after some seconds, and one that is missed on a busy computer is not repeated.
  await expect(async () => {
    await olivia.getByRole('combobox', { name: `Message ${name}` }).pressSequentially('Hm')
    await expect(page.getByText('Olivia Hart is writing…')).toBeVisible({ timeout: 2000 })
  }).toPass({ timeout: 15_000 })
  await olivia.getByRole('combobox', { name: `Message ${name}` }).fill('')
  await menu(olivia, 'Hello Olivia', 'Answer in a thread')
  await olivia.getByRole('combobox', { name: 'Answer' }).fill('In a thread')
  await olivia.keyboard.press('Enter')
  await row(page, 'Hello Olivia').getByRole('button', { name: /1 answer/ }).click()
  await expect(row(page, 'In a thread')).toBeVisible()
  await page.getByRole('button', { name: 'Close thread' }).click()

  await page.getByRole('combobox', { name: `Message ${name}` }).fill('A mistke')
  await page.keyboard.press('Enter')
  await menu(page, 'A mistke', 'Edit')
  await page.getByRole('combobox', { name: 'Change message' }).fill('A mistake')
  await page.keyboard.press('Enter')
  await expect(row(olivia, 'A mistake').getByRole('button', { name: 'edited' })).toBeVisible()
  await menu(page, 'A mistake', 'Delete')
  await page.getByRole('dialog').getByRole('button', { name: 'Delete message' }).click()
  await expect(olivia.getByText('Message deleted')).toBeVisible()
  await expect(olivia.getByText('A mistake')).toHaveCount(0)

  // Out of the channel: the open page empties by itself.
  await page.getByRole('button', { name: 'Only 2 people can read this' }).click()
  await expect(page.getByText('Owners and administrators of the company cannot open it')).toBeVisible()
  await expect(page.getByText(/^Added by Sam Owner on/)).toBeVisible()
  await page.getByRole('button', { name: 'More for Olivia Hart' }).click()
  await page.getByRole('menuitem', { name: 'Remove' }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Remove' }).click()
  await expect(olivia.getByText('You cannot open this chat')).toBeVisible()
  await expect(olivia.getByText('Hello Olivia')).toHaveCount(0)
  await olivia.context().close()
})

test('an owner of the company cannot open a private chat of others', async ({ page, browser }) => {
  const olivia = await colleague(browser, 'olivia.hart')
  const name = unique('secret')
  const id = await channel(olivia, name, 'Private', ['Tom Reed'])
  await say(olivia, `Only for us ${name}`)
  await page.goto(`/chat/${id}`)
  await expect(page.getByText('You cannot open this chat')).toBeVisible()
  await page.goto('/chat')
  await page.getByRole('searchbox', { name: 'Search messages' }).fill(name)
  await expect(page.getByText('Nothing found in the chats you can open.')).toBeVisible()
  await olivia.context().close()
})

test('a room catches up with a message sent while its first page loads', async ({ page, browser }) => {
  const name = unique('While opening')
  const id = await channel(page, name, 'Private', ['Olivia Hart'])
  const reader = await colleague(browser, 'olivia.hart')
  let release!: () => void
  const held = new Promise<void>((resolve) => { release = resolve })
  let captured!: () => void
  const firstPage = new Promise<void>((resolve) => { captured = resolve })
  try {
    await reader.route('**/api/chat/live', (route) => route.abort())
    await reader.reload()
    await reader.route(`**/api/chat/channels/${id}/messages`, async (route) => {
      const response = await route.fetch()
      captured()
      await held
      await route.fulfill({ response })
    }, { times: 1 })
    await reader.goto(`/chat/${id}`)
    await firstPage
    const message = `Sent during ${name}`
    await say(page, message)
    release()
    await expect(row(reader, message)).toHaveCount(1)
  } finally {
    release()
    await reader.context().close()
  }
})

test('a lost connection loses no message and doubles none', async ({ page, browser }) => {
  const name = unique('Train ride')
  const id = await channel(page, name, 'Private', ['Olivia Hart'])
  const olivia = await colleague(browser, 'olivia.hart')
  await olivia.goto(`/chat/${id}`)
  await say(page, 'Before the tunnel')
  await expect(row(olivia, 'Before the tunnel')).toHaveCount(1)
  await expect(olivia.getByRole('combobox', { name: `Message ${name}` })).toBeVisible()

  await olivia.context().setOffline(true)
  for (const text of ['First while away', 'Second while away']) await say(page, text)
  await olivia.getByRole('combobox', { name: `Message ${name}` }).fill('Written in the tunnel')
  await olivia.keyboard.press('Enter')
  await expect(row(olivia, 'Written in the tunnel').getByRole('button', { name: 'Try again' })).toBeVisible()
  await expect(row(page, 'Written in the tunnel')).toHaveCount(0)

  await olivia.context().setOffline(false)
  // What the others wrote comes by itself.
  for (const text of ['First while away', 'Second while away']) await expect(row(olivia, text)).toHaveCount(1, { timeout: 45_000 })
  // The message arrives, but its answer is lost. The second try must not make a second message.
  await olivia.route(`**/api/chat/channels/${id}/messages`, async (route) => {
    if (route.request().method() !== 'POST') return route.fallback()
    await route.fetch()
    await route.abort()
  }, { times: 1 })
  const again = row(olivia, 'Written in the tunnel').getByRole('button', { name: 'Try again' })
  await again.click()
  await expect(row(page, 'Written in the tunnel')).toHaveCount(1)
  if (await again.isVisible()) await again.click()
  await expect(again).toHaveCount(0)
  await page.reload()
  for (const text of ['Before the tunnel', 'First while away', 'Second while away', 'Written in the tunnel']) {
    await expect(row(page, text)).toHaveCount(1)
    await expect(row(olivia, text)).toHaveCount(1)
  }
  await olivia.context().close()
})

test('mentions, reactions, saved and pinned messages, search', async ({ page }) => {
  const name = unique('ideas')
  await channel(page, name, 'Public', ['Tom Reed'])
  const box = page.getByRole('combobox', { name: `Message #${name}` })
  await box.pressSequentially('Ask @tom')
  await page.getByRole('option', { name: 'Tom Reed' }).click()
  await box.pressSequentially(`about ${name}`)
  await page.keyboard.press('Enter')
  const message = row(page, 'Ask @Tom Reed')
  await expect(message).toContainText(`about ${name}`)
  await menu(page, 'Ask @Tom', 'Save for later')
  await expect(message.getByText('Saved', { exact: true })).toBeVisible()
  await menu(page, 'Ask @Tom', 'Pin')
  await expect(message.getByText('Pinned', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: 'More for this chat' }).click()
  await page.getByRole('menuitem', { name: 'Pinned messages' }).click()
  await expect(page.getByRole('heading', { name: 'Pinned messages' })).toBeVisible()
  await page.goto('/chat?view=saved')
  await expect(page.getByRole('main').getByText(`about ${name}`)).toBeVisible()
  await page.goto('/chat')
  await page.getByRole('searchbox', { name: 'Search messages' }).fill(`about ${name}`)
  await page.getByRole('link', { name: new RegExp(name) }).click()
  await expect(row(page, 'Ask @Tom Reed')).toBeVisible()
  await noSidewaysScroll(page)
})

test('files and voice notes', async ({ page }) => {
  await channel(page, unique('files'), 'Private')
  await page.getByLabel('Files', { exact: true }).setInputFiles([{ name: 'list.txt', mimeType: 'text/plain', buffer: Buffer.from('one') }, { name: 'dot.png', mimeType: 'image/png', buffer: Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==', 'base64') }])
  await expect(page.getByText('dot.png')).toBeVisible()
  await expect(page.getByText('list.txt')).toBeVisible()
  await page.getByRole('button', { name: 'Send', exact: true }).click()
  await expect(page.getByRole('img', { name: 'dot.png' })).toBeVisible()
  await expect(page.getByRole('link', { name: 'Download list.txt' })).toBeVisible()

  await page.getByRole('button', { name: 'Record a voice note' }).click()
  await expect(page.getByRole('timer')).toHaveText('Recording 0:02')
  await page.getByRole('button', { name: 'Use' }).click()
  await page.getByRole('button', { name: 'Send', exact: true }).click()
  await page.getByRole('button', { name: /^Play Voice note, 0:0/ }).click()
  await expect.poll(() => page.locator('audio').evaluate((a: HTMLAudioElement) => a.currentTime)).toBeGreaterThan(0)
})

test('a record is shared, and a message becomes a task', async ({ page, browser }) => {
  await page.goto('/')
  const note = unique('Private note')
  const record = await create(page, 'chat.note', { name: note })
  const id = await channel(page, unique('work'), 'Private', ['Olivia Hart'])
  await page.getByRole('button', { name: 'Share a record' }).click()
  const share = page.getByRole('dialog')
  await share.getByLabel('Kind of record').selectOption({ label: 'Note' })
  await share.getByLabel('Record', { exact: true }).fill(note)
  await share.getByRole('option', { name: note }).click()
  await share.getByRole('button', { name: 'Add to message' }).click()
  await say(page, 'Look at this')
  await expect(page.getByRole('link', { name: new RegExp(note) })).toHaveAttribute('href', `/r/chat.note/${record}`)
  const olivia = await colleague(browser, 'olivia.hart')
  await olivia.goto(`/chat/${id}`)
  await expect(olivia.getByText('You cannot open this.')).toBeVisible()
  await expect(olivia.getByText(note)).toHaveCount(0)
  await olivia.context().close()

  await menu(page, 'Look at this', 'Turn into…')
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('Title (required)').fill('Read the note')
  await dialog.getByRole('button', { name: 'Add task' }).click()
  await page.getByRole('link', { name: /Turned into a task · Note Read the note/ }).click()
  await expect(page.getByRole('heading', { name: 'Read the note' })).toBeVisible()
  await expect(page.getByRole('region', { name: 'Team chat' }).getByRole('link', { name: 'Look at this' })).toBeVisible()
})

test('alerts and quiet hours are kept', async ({ page }) => {
  await channel(page, unique('quiet'), 'Private')
  await page.getByRole('button', { name: 'Only you can read this' }).first().click()
  await page.getByRole('button', { name: '8 hours' }).click()
  await expect(page.getByText(/^Muted until/)).toBeVisible()
  await page.goto('/chat')
  await page.getByRole('button', { name: 'New chat and more' }).click()
  await page.getByRole('menuitem', { name: 'Quiet hours' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('Have quiet hours every day').check()
  await dialog.getByLabel('From (required)').fill('23:00')
  await dialog.getByRole('button', { name: 'Save' }).click()
  await expect(dialog).toBeHidden()
  await noSidewaysScroll(page)
})

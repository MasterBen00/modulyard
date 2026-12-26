import { expect, test } from '@playwright/test'
import { noSidewaysScroll, SIGNED_IN, signIn } from './help'

test.use({ storageState: SIGNED_IN, permissions: ['microphone', 'camera'], launchOptions: { args: ['--use-fake-ui-for-media-stream', '--use-fake-device-for-media-stream', '--auto-select-desktop-capture-source=Entire screen'] } })

test('two colleagues call each other and one shows a picture', async ({ page, browser }, info) => {
  // Two calls to the same colleague at once would ring in both windows.
  const name = info.project.name === 'phone' ? 'Tom Reed' : 'Olivia Hart'
  const other = await (await browser.newContext({ storageState: { cookies: [], origins: [] }, permissions: ['microphone', 'camera'] })).newPage()
  await signIn(other, `${name.toLowerCase().replace(' ', '.')}@modulyard.test`, process.env.SAMPLE_PASSWORD!)
  await expect(other.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  await page.goto('/chat')
  await page.getByRole('button', { name: 'New chat and more' }).click()
  await page.getByRole('menuitem', { name: /New message|Message people|New chat/ }).first().click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('combobox').first().fill(name)
  await dialog.getByRole('option', { name }).click()
  await dialog.getByRole('button', { name: /Start|Open|Write/ }).click()
  await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible()
  await page.getByRole('button', { name: 'Call', exact: true }).click()
  const ring = other.getByRole('alertdialog', { name: 'Incoming call' })
  await expect(ring).toContainText('calls you')
  await other.screenshot({ path: `test-results/shots/call-rings-${info.project.name}.png` })
  await ring.getByRole('button', { name: 'Answer' }).click()
  const here = page.getByRole('region', { name: 'Call', exact: true })
  const there = other.getByRole('region', { name: 'Call', exact: true })
  await expect(here.getByText('Connected')).toBeVisible({ timeout: 20_000 })
  await expect(there.getByText('Connected')).toBeVisible()

  await there.getByRole('button', { name: 'Turn the camera on' }).click()
  const picture = here.getByLabel(`Picture of ${name}`)
  await expect(picture).toBeVisible()
  await expect.poll(() => picture.evaluate((v: HTMLVideoElement) => v.videoWidth)).toBeGreaterThan(0)
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/call-${info.project.name}.png` })
  // It goes on while looking at something else.
  await page.goto(page.url())
  await expect(here).toBeHidden()
  await page.getByRole('button', { name: 'Join the call' }).click()
  await expect(picture).toBeVisible({ timeout: 20_000 })
  await here.getByRole('button', { name: 'Make the call larger' }).click()
  await page.screenshot({ path: `test-results/shots/call-large-${info.project.name}.png` })
  await there.getByRole('button', { name: 'Turn the camera off' }).click()
  await expect(picture).toBeHidden()
  await here.getByRole('button', { name: 'Leave the call' }).click()
  await expect(there.getByText('Waiting for others to join.')).toBeVisible()
  await there.getByRole('button', { name: 'Leave the call' }).click()
  await expect(page.getByRole('button', { name: 'Call', exact: true })).toBeVisible()
})

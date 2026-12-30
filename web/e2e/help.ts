import { mkdirSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs'
import { expect, type Browser, type BrowserContextOptions, type Page } from '@playwright/test'

export const SIGNED_IN = 'test-results/signed-in.json'
const ZONE = 'test-results/time-zone.txt'
let zone: string | undefined
/** The time zone of the sample company the tests sign in to. The sign-in step writes it down. */
export const rememberTimeZone = async (page: Page) => writeFileSync(ZONE, await companyTimeZone(page))
/** A day in the time zone of the sample company, which is a different one from UTC for a part of every day. */
export const dayAhead = (days: number, timeZone = (zone ??= readFileSync(ZONE, 'utf8'))) => new Intl.DateTimeFormat('en-CA', { timeZone }).format(Date.now() + days * 86_400_000)

export async function companyTimeZone(page: Page): Promise<string> {
  const { me } = await (await page.request.get('/api/auth/start')).json()
  return me.company.timeZone
}

export async function kitRequest<T>(page: Page, path: string, method = 'GET', body?: object, status?: number): Promise<T> {
  return page.evaluate(async ({ path, method, body, status }) => {
    const token = decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '')
    const response = await fetch(path, { method, headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': token }, body: body && JSON.stringify(body) })
    const text = await response.text()
    if (status === undefined ? !response.ok : response.status !== status) throw new Error(`${method} ${path}: ${response.status} ${text}`)
    return text ? JSON.parse(text) : null
  }, { path, method, body, status })
}

export async function inviteIntoKit(owner: Page, browser: Browser, options: BrowserContextOptions, roleName: string, name = roleName) {
  const { roles } = await kitRequest<{ roles: { name: string; id: string }[] }>(owner, '/api/roles')
  const role = roles.find((r) => r.name === roleName)
  if (!role) throw new Error(`Kit has no ${roleName} role`)
  const email = `${unique('kit').replace(' ', '-')}@example.test`
  await kitRequest(owner, '/api/invitations', 'POST', { email, roleId: role.id })
  const link = await emailedLink(email)
  const coworker = await browser.newPage({ ...options, storageState: { cookies: [], origins: [] } })
  try {
    await coworker.goto(link)
    await kitRequest(coworker, '/api/auth/start')
    await kitRequest(coworker, '/api/auth/invitation/accept', 'POST', { token: new URL(link).hash.slice(1), name, password: 'test-kit-Example-2026!' })
    await coworker.goto(new URL(owner.url()).origin)
    return coworker
  } catch (error) {
    await coworker.context().close()
    throw error
  }
}
export const unique = (name: string) => `${name} ${Math.random().toString(36).slice(2, 9)}`

export async function signIn(page: Page, email: string, password: string) {
  await page.goto('/sign-in')
  await page.getByLabel('Email').fill(email)
  await page.getByLabel('Password').fill(password)
  await page.getByRole('button', { name: 'Sign in' }).click()
}

export async function noSidewaysScroll(page: Page) {
  // Not innerWidth: a phone browser widens that to fit a page that is too wide, which would hide the problem.
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(page.viewportSize()!.width)
}

/** The newest link sent to this address, from the local test mailbox. */
export async function emailedLink(email: string): Promise<string> {
  const mail = process.env.MAIL_URL!
  let id = ''
  await expect.poll(async () => {
    const found = await (await fetch(`${mail}/api/v1/search?query=${encodeURIComponent(`to:"${email}"`)}`)).json()
    return (id = found.messages[0]?.ID ?? '')
  }, { timeout: 15_000 }).not.toBe('')
  const { Text } = await (await fetch(`${mail}/api/v1/message/${id}`)).json()
  return /https?:\/\/\S+/.exec(Text)![0]
}

/** Makes a record the quick way, for things a test needs but does not test. The page must be signed in. */
export async function create(page: Page, type: string, values: object) {
  return page.evaluate(async ([type, values]) => {
    const answer = await fetch(`/api/records/${type}`, { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') }, body: JSON.stringify(values) })
    if (!answer.ok) throw new Error(await answer.text())
    return (await answer.json()).id as string
  }, [type, values] as const)
}

/** Changes a record the quick way. The page must be signed in. */
export async function change(page: Page, type: string, id: string, values: object) {
  await page.evaluate(async ([type, id, values]) => {
    const path = `/api/records/${type}/${id}`
    const { record } = await (await fetch(path)).json()
    const answer = await fetch(path, { method: 'PUT', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') }, body: JSON.stringify({ version: record.version, values }) })
    if (!answer.ok) throw new Error(await answer.text())
  }, [type, id, values] as const)
}

/** Tests run side by side in one company. Those that save the settings of the website take turns, or one undoes what the other saved. */
export async function alone<T>(work: () => Promise<T>): Promise<T> {
  const lock = 'test-results/website-settings.lock'
  for (;;) {
    try {
      mkdirSync(lock)
      break
    } catch {
      // Left behind by a test that was stopped.
      try { if (Date.now() - statSync(lock).mtimeMs > 60_000) rmSync(lock, { recursive: true, force: true }) } catch { /* It was given back just now. */ }
      await new Promise((done) => setTimeout(done, 100))
    }
  }
  try {
    return await work()
  } finally {
    rmSync(lock, { recursive: true, force: true })
  }
}

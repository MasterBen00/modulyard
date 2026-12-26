import { expect, type Page } from '@playwright/test'

export const SIGNED_IN = 'test-results/signed-in.json'
/** A day in the time zone of the sample company, which is a different one from UTC for a part of every day. */
export const dayAhead = (days: number) => new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Dhaka' }).format(Date.now() + days * 86_400_000)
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

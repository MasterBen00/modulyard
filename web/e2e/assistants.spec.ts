import { createHash, randomBytes } from 'node:crypto'
import { expect, test } from '@playwright/test'
import { noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('a person connects their own assistant, accepts what it suggests, and disconnects it', async ({ page, baseURL }) => {
  const assistant = unique('Desk assistant'), back = 'http://localhost:7799/callback'
  const post = async (path: string, body: string, headers: Record<string, string>) => {
    const response = await fetch(baseURL + path, { method: 'POST', body, headers })
    return { status: response.status, body: response.status === 200 || response.status === 201 ? await response.json() : null }
  }
  const json = { 'Content-Type': 'application/json' }

  // The assistant tells who it is and opens the page where the person decides.
  const { client_id } = (await post('/api/open/assistants/register', JSON.stringify({ client_name: assistant, redirect_uris: [back], token_endpoint_auth_method: 'none' }), json)).body
  const verifier = randomBytes(32).toString('base64url')
  const ask = new URLSearchParams({ client_id, redirect_uri: back, response_type: 'code', code_challenge: createHash('sha256').update(verifier).digest('base64url'), code_challenge_method: 'S256', resource: `${new URL(baseURL!).origin}/mcp`, state: 'x1' })
  await page.route(`${back}**`, (route) => route.fulfill({ body: 'Back at the assistant' }))
  await page.goto(`/connect-assistant?${ask}`)
  await expect(page.getByText(`${assistant} wants to use`)).toBeVisible()
  await expect(page.getByText('a program on your computer')).toBeVisible()
  await page.getByRole('button', { name: 'Allow' }).click()
  await expect(page.getByText('Back at the assistant')).toBeVisible()
  const answer = new URL(page.url()).searchParams
  expect(answer.get('state')).toBe('x1')

  const form = new URLSearchParams({ grant_type: 'authorization_code', code: answer.get('code')!, redirect_uri: back, client_id, code_verifier: verifier })
  const { access_token } = (await post('/api/open/assistants/token', String(form), { 'Content-Type': 'application/x-www-form-urlencoded' })).body
  const call = (name: string, args: object) => post('/mcp', JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name, arguments: args } }),
    { ...json, Accept: 'application/json, text/event-stream', Authorization: `Bearer ${access_token}` })

  // What it suggests waits in the app.
  const branch = unique('Assistant branch')
  const suggested = JSON.parse((await call('suggest_change', { kind: 'CREATE', type: 'organisation.branch', title: `Add ${branch}`, values: { name: branch } })).body.result.content[0].text)
  await page.goto(suggested.link)
  const suggestion = page.getByRole('article', { name: `Add ${branch}` })
  await expect(suggestion.getByText(assistant)).toBeVisible()
  await expect(() => noSidewaysScroll(page)).toPass({ timeout: 3_000 })
  await suggestion.getByRole('button', { name: 'Accept' }).click()
  await expect(suggestion).toHaveCount(0)
  await expect.poll(async () => JSON.parse((await call('suggestion_status', { suggestion: suggested.suggestion })).body.result.content[0].text).status).toBe('DONE')

  const connected = page.getByRole('listitem').filter({ hasText: assistant }).filter({ has: page.getByRole('button', { name: /Disconnect/ }) })
  await connected.getByRole('button', { name: /Disconnect/ }).click()
  await expect(connected).toHaveCount(0)
  expect((await call('list_types', {})).status).toBe(401)
})

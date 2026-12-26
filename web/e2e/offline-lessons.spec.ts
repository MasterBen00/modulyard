import { expect, test, type Page } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

const ask = (page: Page, method: string, path: string, body?: object) => page.evaluate(async ([method, path, body]) => {
  const answer = await fetch(path, { method, headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '') }, body: body ? JSON.stringify(body) : undefined })
  const text = await answer.text()
  if (!answer.ok) throw new Error(`${path}: ${text}`)
  return text ? JSON.parse(text) : null
}, [method, path, body] as const)

test('lessons are read without a connection, also after a reload', async ({ page, context }, info) => {
  test.setTimeout(90_000)
  await page.goto('/')
  const name = unique('On the train')
  const id = await create(page, 'learning.course', { name })
  const lessons = ['First', 'Second'].map((title) => ({ key: crypto.randomUUID(), kind: 'PAGE', title, required: true, blocks: [{ type: 'TEXT', text: `Words of ${title}` }] }))
  const { saved } = await ask(page, 'PUT', `/api/m/learning/courses/${id}`, { saved: 1, content: { inOrder: true, certificate: false, sections: [{ key: crypto.randomUUID(), title: 'All', lessons }] } })
  await ask(page, 'POST', `/api/m/learning/courses/${id}/publish`, { saved })
  await ask(page, 'POST', `/api/m/learning/courses/${id}/enrol`, { how: 'PERSON', users: [(await ask(page, 'GET', '/api/auth/start')).me.userId] })

  await page.goto('/learning/offline')
  const box = page.getByRole('region', { name })
  await expect(box.getByRole('button', { name: /^Second/ })).toBeDisabled()
  await expect(page.getByText('This page also opens without a connection.')).toBeVisible({ timeout: 20_000 })
  await context.setOffline(true)
  await page.reload()
  await box.getByRole('button', { name: /^First/ }).click()
  await expect(page.getByText('Words of First')).toBeVisible()
  await page.getByRole('button', { name: 'Done, go on' }).click()
  await expect(page.getByText('Words of Second')).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/lesson-offline-${info.project.name}.png` })
  await page.getByRole('button', { name: 'Back to the list' }).click()
  await expect(box).toContainText('1 of 2 done')
  await page.screenshot({ path: `test-results/shots/lessons-offline-${info.project.name}.png` })
  await context.setOffline(false)
  await expect.poll(async () => (await (await page.request.get('/api/m/learning/my/offline')).json()).courses.find((c: { name: string }) => c.name === name).lessons[0].done, { timeout: 70_000 }).toBe(true)
})

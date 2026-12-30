import { expect, test, type Page } from '@playwright/test'
import { create, inviteIntoKit, kitRequest, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN, actionTimeout: 12_000 })

const endpoint = (id: string) => `/api/law/matters/${id}`
const publicPath = (url: string) => new URL(url).pathname
const officeDay = (offset: number) => {
  const day = new Date(Date.now() + offset * 86_400_000)
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Dhaka' }).format(day)
}
async function inquiry(page: Page, label: string, confidential = false) {
  const name = unique(label)
  const client = await create(page, 'contacts.contact', { name: unique('Client'), kind: 'PERSON', customer: true, email: unique('client').replaceAll(' ', '-') + '@example.test' })
  const id = await create(page, 'law.matter', { name, clientId: client, field: 'Commercial', confidential, identityChecked: true, scopeChecked: true, termsChecked: true, note: 'Private strategy' })
  return { id, name }
}
async function panel(page: Page, id: string, tab?: string) {
  await page.goto(`/r/law.matter/${id}`)
  const box = page.getByRole('main').getByRole('region', { name: 'Law office' })
  await expect(box).toBeVisible()
  if (tab) await box.getByRole('button', { name: tab, exact: true }).click()
  return box
}

test('Monday intake, conflict check and the signed engagement letter', async ({ page, browser }, info) => {
  test.setTimeout(120_000)
  await page.goto('/')
  const lawyer = await inviteIntoKit(page, browser, info.project.use, 'Lawyer')
  const guest = await browser.newPage({ ...info.project.use, storageState: { cookies: [], origins: [] } })
  try {
    const matter = await inquiry(lawyer, 'Monday advice')
    const box = await panel(lawyer, matter.id)
    await box.getByRole('button', { name: 'Check for conflicts' }).click()
    await expect(box.getByText('No matches found.')).toBeVisible()
    await box.getByLabel('Move to').selectOption('OPEN')
    await box.getByRole('button', { name: 'Change matter state' }).click()
    await expect(box.getByRole('button', { name: 'Change matter state' })).toBeVisible()
    await expect.poll(async () => {
      const data = await kitRequest<{ record: { values: { state: string } } }>(lawyer, `/api/records/law.matter/${matter.id}`)
      return data.record.values.state
    }).toBe('OPEN')
    const templateId = await create(page, 'law.template', { name: unique('Advice engagement'), body: 'We will advise on {{matter}}. Your file number is {{number}}.' })
    const letter = await kitRequest<{ id: string }>(lawyer, endpoint(matter.id) + '/letters', 'POST', { templateId, engagement: true })
    const link = await kitRequest<{ url: string }>(lawyer, endpoint(matter.id) + '/letters/' + letter.id + '/send', 'POST')
    await guest.goto(publicPath(link.url))
    await expect(guest.getByText(matter.name, { exact: false })).toBeVisible()
    await guest.getByLabel('Your full name').fill('Mira Ahmed')
    await guest.getByLabel('Type your signature').fill('Mira Ahmed')
    await guest.getByLabel('I agree to this letter').check()
    await guest.getByRole('button', { name: 'Sign letter' }).click()
    await expect(guest.getByText(/Signed by Mira Ahmed/)).toBeVisible()
    await noSidewaysScroll(guest)
    await noSidewaysScroll(lawyer)
  } finally { await guest.close(); await lawyer.close() }
})

test('Midweek deadlines, a second reader and a confidential hearing', async ({ page, browser }, info) => {
  test.setTimeout(120_000)
  await page.goto('/')
  const assistant = await inviteIntoKit(page, browser, info.project.use, 'Assistant')
  const lawyer = await inviteIntoKit(page, browser, info.project.use, 'Lawyer')
  try {
    const matter = await inquiry(assistant, 'Midweek filing')
    await kitRequest(assistant, endpoint(matter.id) + '/state', 'POST', { state: 'OPEN' })
    const name = unique('File the response')
    const date = await kitRequest<{ id: string }>(assistant, endpoint(matter.id) + '/dates', 'POST', { kind: 'DEADLINE', name, dueOn: officeDay(2), critical: true })
    await kitRequest(assistant, endpoint(matter.id) + '/dates/' + date.id + '/confirm', 'POST', {}, 403)
    const box = await panel(lawyer, matter.id, 'Dates')
    await expect(box.getByText('Needs a second person')).toBeVisible()
    await box.getByRole('button', { name: 'Confirm date' }).click()
    await expect(box.getByText('Confirmed', { exact: true })).toBeVisible()
    const secret = await inquiry(page, 'Private hearing', true)
    await kitRequest(page, endpoint(secret.id) + '/state', 'POST', { state: 'OPEN' })
    const dateName = unique('Chambers hearing')
    await kitRequest(page, endpoint(secret.id) + '/dates', 'POST', { kind: 'HEARING', name: dateName, dueOn: officeDay(2), atTime: '10:30', court: 'District Court', place: 'Room 4' })
    await lawyer.goto('/law/week?day=' + officeDay(2))
    await expect(lawyer.getByText(name, { exact: true })).toBeVisible()
    await expect(lawyer.getByText(dateName, { exact: true })).toHaveCount(0)
    await noSidewaysScroll(lawyer)
  } finally { await assistant.close(); await lawyer.close() }
})

test('Friday bill, client retainer approval and the client page', async ({ page, browser }, info) => {
  test.setTimeout(120_000)
  await page.goto('/')
  const manager = await inviteIntoKit(page, browser, info.project.use, 'Office manager')
  const accountant = await inviteIntoKit(page, browser, info.project.use, 'Accountant')
  const guest = await browser.newPage({ ...info.project.use, storageState: { cookies: [], origins: [] } })
  try {
    const m = await inquiry(manager, 'Friday billing')
    const api = endpoint(m.id)
    await kitRequest(manager, api + '/state', 'POST', { state: 'OPEN' })
    await kitRequest(manager, '/api/law/settings/rate', 'PUT', { matterId: m.id, hourly: 1200 })
    const time = await panel(manager, m.id, 'Time')
    await time.getByText('Add time by hand', { exact: true }).click()
    await time.getByLabel('Work done').fill('Review the signed terms')
    await time.getByLabel('Minutes worked').fill('30')
    await time.getByRole('button', { name: 'Save time' }).click()
    await expect(time.getByText('Review the signed terms', { exact: true })).toBeVisible()
    await time.getByRole('button', { name: 'Bills', exact: true }).click()
    await time.getByText('Draft a bill', { exact: true }).click()
    await time.getByRole('button', { name: 'Make draft' }).click()
    await time.getByRole('button', { name: 'Issue invoice' }).click()
    await expect(time.getByRole('link', { name: 'Open invoice' })).toBeVisible()
    const { bills } = await kitRequest<{ bills: { id: string; balance: number | string }[] }>(manager, api)
    const before = Number(bills[0]!.balance)
    expect(before).toBeGreaterThan(100)
    await kitRequest(manager, api + '/trust', 'POST', { key: crypto.randomUUID(), kind: 'RECEIPT', reason: 'Retainer', amount: '500' })
    const movement = await kitRequest<{ id: string }>(manager, api + '/trust', 'POST', { key: crypto.randomUUID(), kind: 'BILL', reason: 'Use part of retainer', amount: '100', billId: bills[0]!.id })
    await kitRequest(manager, api + '/trust/' + movement.id, 'POST', { approve: true }, 403)
    const bank = await panel(accountant, m.id, 'Client money')
    await bank.getByRole('button', { name: 'Approve movement' }).click()
    await expect(bank.getByText('Waiting for approval')).toHaveCount(0)
    const { url } = await kitRequest<{ url: string }>(manager, api + '/portal/send', 'POST')
    await guest.goto(publicPath(url))
    await expect(guest.getByRole('heading', { name: 'Your matter' })).toBeVisible()
    await expect(guest.getByText('Private strategy')).toHaveCount(0)
    const { bills: after, trustBalance } = await kitRequest<{ bills: { balance: number | string }[]; trustBalance: number | string }>(manager, api)
    expect(Number(trustBalance)).toBe(400)
    expect(Number(after[0]!.balance)).toBe(before - 100)
    await noSidewaysScroll(accountant)
    await noSidewaysScroll(guest)
  } finally { await accountant.close(); await guest.close(); await manager.close() }
})

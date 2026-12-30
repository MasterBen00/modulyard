import { expect, test, type Page } from '@playwright/test'
import { create, dayAhead, emailedLink, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN, actionTimeout: 12_000 })

async function request<T>(page: Page, path: string, method = 'GET', body?: object): Promise<T> {
  return page.evaluate(async ({ path, method, body }) => {
    const token = decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '')
    const response = await fetch(path, { method, headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': token }, body: body && JSON.stringify(body) })
    if (!response.ok) throw new Error(`${method} ${path}: ${response.status} ${await response.text()}`)
    const text = await response.text()
    return text ? JSON.parse(text) : null
  }, { path, method, body })
}

test('the Courier kit resolves a failed stop and settles driver cash in the merchant statement', async ({ page, browser }, info) => {
  test.setTimeout(150_000)
  await page.goto('/')
  const origin = new URL(page.url()).origin
  const { roles } = await request<{ roles: { id: string; name: string }[] }>(page, '/api/roles')
  const staff: Page[] = []
  try {
    for (const name of ['Dispatcher', 'Driver', 'Cash desk', 'Accountant']) {
      const role = roles.find((r) => r.name === name)
      expect(role).toBeDefined()
      const email = `${unique('courier').replace(' ', '-')}@example.test`
      await request(page, '/api/invitations', 'POST', { email, roleId: role!.id })
      const link = await emailedLink(email)
      const colleague = await browser.newPage({ ...info.project.use, storageState: { cookies: [], origins: [] } })
      staff.push(colleague)
      await colleague.goto(link)
      await request(colleague, '/api/auth/start')
      await request(colleague, '/api/auth/invitation/accept', 'POST', { token: new URL(link).hash.slice(1), name, password: 'test-courier-Example-2026!' })
      await colleague.goto(origin)
    }
    const [dispatcher, driver, cashDesk, accountant] = staff as [Page, Page, Page, Page]
    const date = dayAhead(0)
    const userId = (await request<{ userId: string }>(driver, '/api/auth/me')).userId
    const driverId = await create(page, 'delivery.driver', { name: unique('Driver'), userId })
    const contact = await create(page, 'contacts.contact', { name: unique('Merchant'), kind: 'ORGANISATION', customer: true })
    const merchant = await create(dispatcher, 'delivery.merchant', { contactId: contact, settleInBooks: true, cashPercent: 10 })
    const reason = await create(page, 'delivery.reason', { name: 'Nobody at the door' + unique('') })
    const recipient = unique('Failed recipient')
    const failed = await create(dispatcher, 'delivery.job', { recipient, address: '15 North Road', date, proof: 'NONE' })
    const paid = await create(dispatcher, 'delivery.job', { recipient: unique('Cash recipient'), address: '42 West Road', date, proof: 'NONE', merchantId: merchant, charge: 20, cashDue: 100 })
    const route = await request<{ id: string }>(dispatcher, '/api/delivery/assign', 'POST', { driver: driverId, date, jobs: [failed, paid], handed: true })
    const { stops } = await request<{ stops: { id: string; job: string }[] }>(dispatcher, `/api/delivery/routes/${route.id}`)
    const drive = (kind: string, fields: object) => request(driver, '/api/delivery/drive/act', 'POST', { kind, ...fields, key: crypto.randomUUID(), at: new Date().toISOString() })
    await drive('START', { routeId: route.id })
    await drive('FAILED', { stopId: stops.find((s) => s.job === failed)!.id, reasonId: reason })
    await drive('DONE', { stopId: stops.find((s) => s.job === paid)!.id, cash: 100 })
    await drive('END', { routeId: route.id })

    await dispatcher.goto(`${origin}/delivery/exceptions`)
    const queue = dispatcher.getByRole('list', { name: 'Dispatch exceptions' })
    await expect(queue.getByRole('link', { name: new RegExp(recipient) })).toBeVisible()
    await expect(queue).toContainText('Failed attempt')
    await noSidewaysScroll(dispatcher)
    await queue.getByRole('link', { name: new RegExp(recipient) }).click()
    await dispatcher.getByRole('button', { name: 'Try again', exact: true }).click()
    await dispatcher.goto(`${origin}/delivery/exceptions`)
    await expect(dispatcher.getByText(recipient, { exact: false })).toHaveCount(0)

    const handover = await request<{ id: string }>(cashDesk, '/api/delivery/handovers', 'POST', { driver: driverId, amount: 100, key: crypto.randomUUID() })
    await accountant.goto(`${origin}/r/delivery.handover/${handover.id}`)
    const banks = await (await request<{ id: string; name: string; cash: boolean }[]>(accountant, '/api/delivery/accounts/banks')).filter((b) => !b.cash)
    const bank = banks.find((b) => b.name === 'Bank') ?? banks[0]!
    const dialog = accountant.getByRole('dialog')
    await accountant.getByRole('button', { name: 'Post to Accounting', exact: true }).click()
    await dialog.getByLabel('Bank account').selectOption(bank.id)
    await dialog.getByRole('button', { name: 'Post to Accounting' }).click()
    await expect(dialog).toBeHidden()
    const handoverRecord = await request<{ record: { values: { entryId: string } } }>(accountant, `/api/records/delivery.handover/${handover.id}`)
    const bankReference = unique('Courier cash deposit')
    await accountant.evaluate(async ({ bankId, date, bankReference }) => {
      const form = new FormData()
      form.set('file', new Blob([`Date,Description,Amount\n${date},${bankReference},100\n`], { type: 'text/csv' }), 'courier-bank.csv')
      const token = decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '')
      const response = await fetch(`/api/accounting/bank/${bankId}/import`, { method: 'POST', headers: { 'X-XSRF-TOKEN': token }, body: form })
      if (!response.ok) throw new Error(await response.text())
    }, { bankId: bank.id, date, bankReference })
    const bankView = await request<{ lines: { id: string; description: string }[] }>(accountant, `/api/accounting/bank/${bank.id}`)
    const bankLine = bankView.lines.find((line) => line.description === bankReference)
    expect(bankLine).toBeDefined()
    await request(accountant, `/api/accounting/bank/lines/${bankLine!.id}/match`, 'POST', { type: 'accounting.entry', id: handoverRecord.record.values.entryId })

    const payout = await create(accountant, 'delivery.payout', { merchantId: merchant, untilDate: date })
    await accountant.goto(`${origin}/r/delivery.payout/${payout}`)
    await accountant.getByRole('button', { name: 'Post merchant payout' }).click()
    await dialog.getByLabel('Bank account').selectOption(bank.id)
    await dialog.getByRole('button', { name: 'Post to Accounting' }).click()
    await expect(dialog).toBeHidden()
    const payoutRecord = await request<{ record: { values: { state: string; net: number; entryId: string } } }>(accountant, `/api/records/delivery.payout/${payout}`)
    expect(payoutRecord.record.values.state).toBe('PAID')
    expect(Number(payoutRecord.record.values.net)).toBe(70)
    expect(payoutRecord.record.values.entryId).toBeTruthy()
    await accountant.goto(`${origin}/r/delivery.merchant/${merchant}`)
    const statement = accountant.getByRole('region', { name: 'Merchant statement' })
    await expect(statement).toContainText('Matched to bank statement')
    await expect(statement.getByRole('link', { name: 'Accounting entry' })).toHaveCount(2)
    await noSidewaysScroll(accountant)
  } finally {
    await Promise.all(staff.map((person) => person.context().close()))
  }
})

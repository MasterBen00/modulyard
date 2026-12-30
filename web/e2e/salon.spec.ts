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

test('Salon resolves an absence across branches and reconciles the customer deposit', async ({ page, browser }, info) => {
  test.setTimeout(150_000)
  await page.goto('/')
  const origin = new URL(page.url()).origin
  const { roles } = await request<{ roles: { id: string; name: string }[] }>(page, '/api/roles')
  const staff: Page[] = []
  try {
    for (const name of ['Front desk', 'Specialist', 'Accountant']) {
      const role = roles.find((r) => r.name === name)
      expect(role).toBeDefined()
      const email = `${unique('salon').replace(' ', '-')}@example.test`
      await request(page, '/api/invitations', 'POST', { email, roleId: role!.id })
      const link = await emailedLink(email)
      const colleague = await browser.newPage({ ...info.project.use, storageState: { cookies: [], origins: [] } })
      staff.push(colleague)
      await colleague.goto(link)
      await request(colleague, '/api/auth/start')
      await request(colleague, '/api/auth/invitation/accept', 'POST', { token: new URL(link).hash.slice(1), name, password: 'test-salon-Example-2026!' })
      await colleague.goto(origin)
    }
    const [desk, specialist, accountant] = staff as [Page, Page, Page]
    const date = dayAhead(5)
    const northName = unique('North')
    const north = await create(page, 'organisation.branch', { name: northName })
    const south = await create(page, 'organisation.branch', { name: unique('South') })
    const weekdays = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY']
    const schedule = await create(page, 'bookings.schedule', { name: unique('Every day'), hours: weekdays.map((weekday) => ({ weekday, opens: '09:00', closes: '17:00' })) })
    const specialistUser = (await request<{ userId: string }>(specialist, '/api/auth/me')).userId
    const resource = (name: string, branchId: string, userId?: string) => create(page, 'bookings.resource', { name, kind: 'PERSON', branchId, scheduleId: schedule, userId })
    const awayName = unique('Away stylist')
    const availableName = unique('Available stylist')
    const busyName = unique('Busy stylist')
    const away = await resource(awayName, north)
    const busy = await resource(busyName, north, specialistUser)
    const alias = await resource(unique('South stylist'), south, specialistUser)
    const available = await resource(availableName, north)
    const service = (name: string, branchId: string, resources: string[]) => create(page, 'bookings.service', {
      name, kind: 'ONE', minutes: 60, price: 100, depositPercent: 30, branchId, needs: resources.map((resourceId) => ({ need: 'Stylist', resourceId })),
    })
    const northCut = await service(unique('North cut'), north, [away, busy, available])
    const southService = unique('South cut')
    const southCut = await service(southService, south, [alias])
    const customerName = unique('Private guest')
    const contact = await create(page, 'contacts.contact', { name: customerName, kind: 'PERSON', customer: true })
    const busyBooking = await create(desk, 'bookings.booking', { serviceId: southCut, contactId: contact, date, time: '10:00' })
    const booking = await create(desk, 'bookings.booking', { serviceId: northCut, contactId: contact, date, time: '10:00', resources: [{ resourceId: away }] })

    await specialist.goto(`${origin}/bookings/calendar`)
    await specialist.getByRole('button', { name: 'Subscribe to my bookings' }).click()
    await specialist.getByRole('button', { name: 'Create address' }).click()
    const address = await specialist.getByRole('textbox', { name: 'Private calendar address' }).inputValue()
    const feed = await fetch(address)
    expect(feed.ok).toBeTruthy()
    const ical = await feed.text()
    expect(ical).toContain(`UID:${busyBooking}@modulyard`)
    expect(ical).not.toContain(customerName)
    expect(ical).not.toContain(booking)

    await desk.goto(`${origin}/r/bookings.booking/${booking}`)
    const money = desk.getByRole('region', { name: 'Money' })
    await money.getByRole('button', { name: 'Record payment' }).click()
    const dialog = desk.getByRole('dialog')
    await expect(dialog.getByLabel('Amount (required)')).toHaveValue(/^30(\.0+)?$/)
    await dialog.getByLabel('Amount (required)').fill('10')
    await dialog.getByRole('button', { name: 'Record', exact: true }).click()
    await expect(dialog).toBeHidden()

    await desk.goto(`${origin}/bookings/stand-ins`)
    await desk.getByRole('combobox', { name: 'Who is away?' }).fill(awayName)
    await desk.getByRole('option', { name: awayName }).click()
    await desk.getByLabel('Until', { exact: true }).fill(date)
    await desk.getByLabel('From', { exact: true }).fill(date)
    const jobs = desk.getByRole('list', { name: 'Bookings to hand over' })
    await expect(jobs).toContainText(northName)
    const choice = jobs.getByRole('combobox', { name: `Who takes over ${customerName}, 10:00` })
    await expect(choice).toHaveValue(available)
    expect(await choice.locator('option').allTextContents()).not.toContain(busyName)
    await desk.getByRole('checkbox', { name: /Take no new bookings/ }).check()
    await desk.getByLabel('Why', { exact: true }).fill('Away today')
    await noSidewaysScroll(desk)
    await desk.getByRole('button', { name: 'Hand over 1 booking' }).click()
    await expect(desk.getByText('has no bookings on these days', { exact: false })).toBeVisible()
    const result = await request<{ record: { values: { branchId: string; resources: { resourceId: string }[] } } }>(desk, `/api/records/bookings.booking/${booking}`)
    expect(result.record.values.branchId).toBe(north)
    expect(result.record.values.resources.map((row) => row.resourceId)).toEqual([available])

    await desk.goto(`${origin}/r/bookings.booking/${booking}`)
    await desk.getByRole('button', { name: 'Move', exact: true }).click()
    await dialog.getByRole('checkbox', { name: 'Move to another branch' }).check()
    await dialog.getByRole('combobox', { name: 'Service at the new branch' }).fill(southService)
    await dialog.getByRole('option', { name: southService }).click()
    await dialog.getByLabel('Time', { exact: true }).fill('11:00')
    await dialog.getByRole('button', { name: 'Move', exact: true }).click()
    await expect(dialog).toBeHidden()
    const moved = await request<{ record: { values: { branchId: string; resources: { resourceId: string }[] } } }>(desk, `/api/records/bookings.booking/${booking}`)
    expect(moved.record.values.branchId).toBe(south)
    expect(moved.record.values.resources.map((row) => row.resourceId)).toEqual([alias])
    await money.getByRole('button', { name: 'Record payment' }).click()
    await expect(dialog.getByLabel('Amount (required)')).toHaveValue(/^20(\.0+)?$/)
    await dialog.getByRole('button', { name: 'Record', exact: true }).click()
    await expect(dialog).toBeHidden()
    await accountant.goto(`${origin}/r/bookings.booking/${booking}`)
    const received = await request<{ paid: number; depositDue: number; left: number; payments: { id: string; amount: number }[] }>(accountant, `/api/bookings/${booking}/money`)
    expect(Number(received.paid)).toBe(30)
    expect(Number(received.depositDue)).toBe(0)
    expect(Number(received.left)).toBe(70)
    expect(received.payments.map((payment) => Number(payment.amount))).toEqual([10, 20])
    const receipt = await request<{ record: { values: { state: string } } }>(accountant, `/api/records/accounting.receipt/${received.payments[1]!.id}`)
    expect(receipt.record.values.state).toBe('POSTED')
    await expect(accountant.getByRole('region', { name: 'Money' }).getByRole('link')).toHaveCount(2)
  } finally {
    await Promise.all(staff.map((person) => person.context().close()))
  }
})

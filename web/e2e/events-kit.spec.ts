import { expect, test, type Page } from '@playwright/test'
import { create, inviteIntoKit, kitRequest, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN, actionTimeout: 12_000 })

const values = async (page: Page, type: string, id: string) => (await kitRequest<{ record: { values: Record<string, unknown> } }>(page, `/api/records/${type}/${id}`)).record.values
const hour = (from: number) => new Date(Date.now() + from * 3_600_000).toISOString()

test('From the plan of the seats to the door and the books', async ({ page, browser }, info) => {
  test.setTimeout(240_000)
  await page.goto('/')
  const origin = new URL(page.url()).origin
  const manager = await inviteIntoKit(page, browser, info.project.use, 'Event manager')
  const office = await inviteIntoKit(page, browser, info.project.use, 'Box office')
  const door = await inviteIntoKit(page, browser, info.project.use, 'Door')
  const accountant = await inviteIntoKit(page, browser, info.project.use, 'Accountant')
  const guest = await browser.newPage({ ...info.project.use, storageState: { cookies: [], origins: [] } })
  try {
    // The manager draws the hall and plans an evening.
    const hall = await create(manager, 'events.hall', { name: unique('Mill'), areas: [{ name: 'Stalls', kind: 'SEATS', seatRows: 2, seats: 5, letters: true, missing: 'A1', wheelchair: 'B5' }, { name: 'Standing', kind: 'FREE', places: 2 }] })
    await manager.goto(`${origin}/r/events.hall/${hall}`)
    await expect(manager.getByRole('region', { name: 'Plan' })).toContainText('Stalls 9')
    const name = unique('River Lights')
    const event = await create(manager, 'events.event', {
      name, startsAt: hour(3), endsAt: hour(6), hallId: hall, listed: true, mostPerBooking: 6, payDays: 3, fee: 2, payLater: true, cancelDays: 0, about: 'Piano and strings',
      kinds: [{ name: 'Seat', area: 'Stalls', price: 20 }, { name: 'Standing', area: 'Standing', price: 10 }], questions: [{ text: 'What do you eat?', kind: 'CHOICE', choices: 'Fish, Rice', each: true, needed: true }], costs: [{ text: 'Hall', planned: 15 }],
    })
    const code = unique('river').replace(' ', '-')
    await create(manager, 'events.code', { name: code, eventId: event, percent: 10, amount: 0 })
    await manager.goto(`${origin}/r/events.event/${event}`)
    await kitRequest(manager, `/api/records/events.event/${event}/actions/open`, 'POST')
    await manager.reload()
    const address = await manager.getByRole('region', { name: 'Tickets', exact: true }).getByRole('link', { name: 'Open', exact: true }).getAttribute('href')

    // A guest chooses two seats on the plan, uses a code and reserves.
    await guest.goto(origin + new URL(address!).pathname)
    await expect(guest.getByRole('heading', { name })).toBeVisible()
    await noSidewaysScroll(guest)
    await guest.getByLabel(/^Code/).fill(code)
    await guest.getByRole('button', { name: 'Use it' }).click()
    await expect(guest.getByRole('listitem').filter({ hasText: 'Seat' }).first()).toContainText('18')
    const more = guest.getByRole('button', { name: 'One Seat more' })
    await more.click()
    await more.click()
    await guest.getByRole('button', { name: 'Choose seats' }).click()
    const plan = guest.getByRole('dialog')
    await plan.getByRole('button', { name: 'Seat A2', exact: true }).click()
    await plan.getByRole('button', { name: 'Seat A3', exact: true }).click()
    await guest.screenshot({ path: info.outputPath('seats.png') })
    await plan.getByRole('button', { name: 'Take these seats' }).click()
    await guest.getByRole('button', { name: 'Reserve' }).click()
    await expect(guest.getByText('Enter your name.').or(guest.getByText(/Please answer/)).first()).toBeVisible()
    await guest.getByLabel(/^What do you eat/).nth(0).selectOption('Fish')
    await guest.getByLabel(/^What do you eat/).nth(1).selectOption('Rice')
    await guest.getByLabel(/^Your name/).fill('Ada Guest')
    await guest.getByLabel(/^Email/).fill(`${unique('ada').replace(' ', '-').toLowerCase()}@example.test`)
    await guest.getByLabel(/may keep these details for my tickets/).check()
    await noSidewaysScroll(guest)
    await guest.screenshot({ path: info.outputPath('buy.png'), fullPage: true })
    await guest.getByRole('button', { name: 'Reserve' }).click()
    await expect(guest).toHaveURL(/\/tickets\//)
    await expect(guest.getByRole('heading', { name: 'Your places are kept' })).toBeVisible()
    await expect(guest.getByRole('img', { name: /^QR code/ })).toHaveCount(0)

    // The box office takes the money, and the tickets are on the page of the guest.
    const [booking] = (await kitRequest<{ rows: { id: string }[] }>(office, '/api/records/events.booking/find', 'POST', { filters: [{ field: 'eventId', operator: 'is', value: event }] })).rows
    await office.goto(`${origin}/r/events.booking/${booking!.id}`)
    const bill = office.getByRole('region', { name: 'Payment' })
    await bill.getByRole('button', { name: 'Record payment' }).click()
    await office.getByRole('dialog').getByRole('button', { name: 'Save' }).click()
    await expect.poll(async () => (await values(office, 'events.booking', booking!.id)).state).toBe('CONFIRMED')
    await guest.reload()
    await expect(guest.getByRole('img', { name: /^QR code/ })).toHaveCount(2)
    await expect(guest.getByText('Seat, Stalls, A2')).toBeVisible()
    await noSidewaysScroll(guest)
    await guest.screenshot({ path: info.outputPath('tickets.png'), fullPage: true })

    // One ticket goes to a friend, and the old code is worth nothing.
    const codes = async () => (await kitRequest<{ tickets: { code: string }[] }>(office, `/api/events/bookings/${booking!.id}`)).tickets.map((t) => t.code)
    const before = await codes()
    await guest.getByRole('button', { name: /^Give the ticket of/ }).nth(1).click()
    await guest.getByRole('dialog').getByLabel(/^Their name/).fill('Bo Friend')
    await guest.getByRole('dialog').getByRole('button', { name: 'Give it' }).click()
    await expect(guest.getByText('Bo Friend')).toBeVisible()
    const after = await codes()
    expect(after[1]).not.toBe(before[1])

    // The box office sells the places to stand, and the next guest goes on the waiting list.
    await office.goto(`${origin}/events/desk/${event}`)
    const stand = office.getByRole('button', { name: 'One Standing more' })
    await stand.click()
    await stand.click()
    await expect(stand).toBeDisabled()
    await noSidewaysScroll(office)
    await office.screenshot({ path: info.outputPath('desk.png'), fullPage: true })
    await office.getByRole('button', { name: 'Sell', exact: true }).click()
    await expect(office).toHaveURL(/events\.booking\//)
    await guest.goto(origin + new URL(address!).pathname)
    await guest.getByRole('button', { name: 'Sold out. Tell me when places are free' }).click()
    const list = guest.getByRole('dialog')
    await list.getByLabel(/^Your name/).fill('Cleo Waits')
    await list.getByLabel(/^Email/).fill(`${unique('cleo').replace(' ', '-').toLowerCase()}@example.test`)
    await list.getByLabel(/may keep these details/).check()
    await list.getByRole('button', { name: 'Put me on the list' }).click()
    await expect(guest.getByRole('status').filter({ hasText: 'waiting list' })).toBeVisible()

    // The door lets a ticket in once, goes on without a connection, and sends the rest later.
    await door.goto(`${origin}/events/door/${event}`)
    await door.getByLabel('Barcode').fill(after[0]!)
    await door.getByRole('button', { name: 'Check' }).click()
    await expect(door.getByText('Welcome in')).toBeVisible()
    await door.getByLabel('Barcode').fill(before[1]!)
    await door.getByRole('button', { name: 'Check' }).click()
    await expect(door.getByText('No ticket of ours')).toBeVisible()
    await door.context().setOffline(true)
    await door.getByLabel('Barcode').fill(after[1]!)
    await door.getByRole('button', { name: 'Check' }).click()
    await expect(door.getByText('Welcome in')).toBeVisible()
    await expect(door.getByText('1 scan to send.')).toBeVisible()
    await door.getByLabel('Barcode').fill(after[0]!)
    await door.getByRole('button', { name: 'Check' }).click()
    await expect(door.getByText('Was used already')).toBeVisible()
    await noSidewaysScroll(door)
    await door.screenshot({ path: info.outputPath('door.png'), fullPage: true })
    await door.context().setOffline(false)
    await expect(door.getByText('1 scan to send.')).toBeHidden({ timeout: 30_000 })
    expect((await kitRequest<{ came: number }>(door, `/api/events/door/${event}`)).came).toBe(2)

    // The accountant sees the result and puts the sales in the books.
    await accountant.goto(`${origin}/r/events.event/${event}`)
    const money = accountant.getByRole('region', { name: 'Money of this event' })
    // Two seats at 18 and two at 10, and the fee twice, without the 15 for the hall.
    await expect(money).toContainText('60')
    await expect(money).toContainText('45')
    await money.getByRole('button', { name: 'Put the sales in the books' }).click()
    await expect(money.getByRole('button', { name: 'Put the sales in the books' })).toBeHidden()
    expect((await values(accountant, 'events.booking', booking!.id)).billed).toBe(true)
  } finally {
    for (const p of [manager, office, door, accountant, guest]) await p.context().close()
  }
})

import { expect, test, type Page } from '@playwright/test'
import { create, emailedLink, inviteIntoKit, kitRequest, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN, actionTimeout: 12_000 })

interface Info { state: string; held: string; passes: { person: string; code: string }[]; page: string; goods: { id: string; number: string; remaining: number }[]; today: string }
const info = (page: Page, id: string) => kitRequest<Info>(page, `/api/storerooms/contracts/${id}`)
const bill = (page: Page, id: string) => kitRequest<{ left: string; charged: string; accounts: { id: string }[] }>(page, `/api/accounting/running/storerooms.contract/${id}`)
/** One house that never closes, with a small room and a second one, in the hands of the manager. */
async function house(page: Page) {
  const houseId = await create(page, 'storerooms.house', { name: unique('Harbour House'), address: '4 Dock Road', online: true, payOnline: false, terms: 'Pay on time.\nKeep nothing alive in the room.', opens: '00:00', closes: '00:00', noticeDays: 0, coverBasic: 1, coverExtended: 2 })
  const floorId = await create(page, 'storerooms.floor', { name: 'Ground floor', houseId })
  const names = [unique('A'), unique('B')]
  const rooms: string[] = []
  for (const [i, name] of names.entries()) rooms.push(await create(page, 'storerooms.room', { name, floorId, kind: 'ROOM', size: 'SMALL', area: 4, price: 300, deposit: 100, features: ['heated'], gridRow: 1, gridColumn: i + 1 }))
  return { houseId, floorId, names, rooms }
}

test('A room is rented online, its code opens the page of the renter, and the desk collects', async ({ page, browser }, project) => {
  test.setTimeout(180_000)
  await page.goto('/')
  const origin = new URL(page.url()).origin
  const manager = await inviteIntoKit(page, browser, project.project.use, 'Store manager')
  const desk = await inviteIntoKit(page, browser, project.project.use, 'Front desk')
  const guest = await browser.newPage({ ...project.project.use, storageState: { cookies: [], origins: [] } })
  try {
    const h = await house(manager)
    const { page: rent } = await kitRequest<{ page: string }>(manager, `/api/storerooms/houses/${h.houseId}/gate`)
    await guest.goto(origin + new URL(rent).pathname)
    await expect(guest.getByRole('heading', { name: 'Rent a storage room', level: 1 })).toBeVisible()
    if (await guest.getByLabel('House').count()) await guest.getByLabel('House').selectOption(h.houseId)
    await guest.getByText('Small', { exact: true }).click()
    await guest.getByText('Basic cover', { exact: true }).click()
    await guest.getByLabel('What your goods are worth').fill('1000')
    await expect(guest.getByText(/^This costs .*10/)).toBeVisible()
    const email = `${unique('renter').replace(' ', '-')}@example.test`
    const name = unique('Noor')
    await guest.getByLabel(/^Your name/).fill(name)
    await guest.getByLabel(/^Email/).fill(email)
    await guest.getByLabel(/^Sign with your full name/).fill(name)
    await guest.getByRole('button', { name: 'Rent the room' }).click()
    await expect(guest.getByRole('alert').first()).toBeVisible()
    await guest.getByLabel(/^I read the terms/).check()
    await noSidewaysScroll(guest)
    await guest.screenshot({ path: project.outputPath('rent.png'), fullPage: true })
    await guest.getByRole('button', { name: 'Rent the room' }).click()
    await expect(guest.getByRole('heading', { name: 'Please look in your mail' })).toBeVisible()
    const link = new URL(await emailedLink(email))
    await guest.goto(origin + link.pathname + link.search)
    await guest.getByRole('button', { name: 'Yes, rent the room' }).click()
    await expect(guest.getByRole('heading', { name: 'The room is yours' })).toBeVisible()
    await guest.getByRole('link', { name: 'Open my page' }).click()
    await expect(guest.getByRole('heading', { name: /^Room A/ })).toBeVisible()

    // The desk sees who has the room, and takes the money.
    await desk.goto(`${origin}/storage/plan?house=${h.houseId}`)
    await noSidewaysScroll(desk)
    await desk.screenshot({ path: project.outputPath('plan.png'), fullPage: true })
    await desk.getByRole('button', { name: new RegExp(`Rented, ${name}`) }).click()
    await expect(desk.getByRole('region', { name: 'Who may come in' })).toBeVisible()
    const id = desk.url().split('/').pop()!
    const code = (await info(desk, id)).passes[0]!.code
    await expect(guest.getByText(code.replace(/^(\d{4})/, '$1 '))).toBeVisible()
    await expect.poll(async () => Number((await bill(desk, id)).left)).toBeGreaterThan(0)
    const owed = await bill(manager, id)
    await kitRequest(manager, `/api/accounting/running/storerooms.contract/${id}/payments`, 'POST', { amount: owed.left, accountId: owed.accounts[0]!.id, method: 'CASH', requestId: crypto.randomUUID() })
    expect(Number((await info(desk, id)).held)).toBe(100)

    // Files go into the store, and the customer asks for a box.
    await desk.reload()
    await desk.getByRole('button', { name: 'Take boxes in' }).click()
    const box = desk.getByRole('dialog')
    await box.getByLabel(/^What is in them/).fill('Old files')
    await box.getByLabel(/^How many boxes/).fill('5')
    await box.getByLabel(/^Place in the store/).fill('Rack 4')
    await box.getByLabel(/^Price of a box/).fill('2')
    await box.getByRole('button', { name: 'Take them in' }).click()
    await expect(box).toBeHidden()
    await expect(desk.getByRole('link', { name: 'Old files' })).toBeVisible()
    await desk.screenshot({ path: project.outputPath('contract.png'), fullPage: true })
    await noSidewaysScroll(desk)
    await guest.reload()
    await guest.getByRole('button', { name: 'Bring back Old files' }).click()
    await guest.getByRole('dialog').getByLabel(/^How many of/).fill('2')
    await guest.getByRole('button', { name: 'Ask for it' }).click()
    await expect(guest.getByText('Bring back 2 boxes: Asked')).toBeVisible()
    await noSidewaysScroll(guest)
    await guest.screenshot({ path: project.outputPath('mine.png'), fullPage: true })
    await desk.goto(`${origin}/storage/today`)
    await desk.getByRole('region', { name: 'Boxes to bring or destroy' }).getByRole('listitem').filter({ hasText: name }).getByRole('button', { name: /^Done/ }).click()
    await expect.poll(async () => (await info(desk, id)).goods[0]!.remaining).toBe(3)
    await noSidewaysScroll(desk)

    // The customer leaves today, and the desk checks the room.
    await guest.reload()
    await guest.getByRole('button', { name: 'I want to leave' }).click()
    const today = (await info(desk, id)).today
    const until = new Date(`${today}T00:00:00Z`)
    until.setUTCDate(until.getUTCDate() + 1)
    await guest.getByRole('dialog').getByLabel(/^Room is empty on/).fill(until.toISOString().slice(0, 10))
    await guest.getByRole('button', { name: 'Send my notice' }).click()
    await expect(guest.getByRole('button', { name: 'Change my last day' })).toBeVisible()
    await expect(desk.getByRole('region', { name: 'Coming and leaving' })).toBeVisible()
  } finally { for (const p of [manager, desk, guest]) await p.close() }
})

test('The desk rents a free room from the plan, and the caretaker does a round', async ({ page, browser }, project) => {
  test.setTimeout(120_000)
  await page.goto('/')
  const origin = new URL(page.url()).origin
  const desk = await inviteIntoKit(page, browser, project.project.use, 'Front desk')
  const caretaker = await inviteIntoKit(page, browser, project.project.use, 'Caretaker')
  try {
    const h = await house(page)
    const customer = unique('Ines')
    await create(page, 'contacts.contact', { name: customer, kind: 'PERSON', customer: true, email: `${unique('ines').replace(' ', '-')}@example.test` })
    await desk.goto(`${origin}/storage/plan?house=${h.houseId}`)
    await desk.getByRole('button', { name: `${h.names[1]}, Free` }).click()
    const dialog = desk.getByRole('dialog')
    await dialog.getByLabel(/^Customer/).fill(customer)
    await desk.getByRole('option', { name: new RegExp(customer) }).click()
    await dialog.getByLabel(/^Signed by/).fill(customer)
    await dialog.getByLabel(/^They read the terms/).check()
    await desk.screenshot({ path: project.outputPath('desk.png') })
    await dialog.getByRole('button', { name: 'Rent the room' }).click()
    await expect(desk.getByRole('region', { name: 'Rental' })).toContainText(h.names[1]!)

    // Nobody gets the same room twice.
    await kitRequest(desk, '/api/storerooms/contracts', 'POST', { roomId: h.rooms[1], contactId: null, signature: 'x', agreed: true, requestKey: crypto.randomUUID() }, 422)

    await caretaker.goto(`${origin}/r/storerooms.floor/${h.floorId}`)
    await caretaker.getByRole('button', { name: 'Start a round' }).click()
    const round = unique('Locks')
    await caretaker.getByRole('dialog').getByLabel(/^What to look at/).fill(round)
    await caretaker.getByRole('dialog').getByRole('button', { name: 'Start' }).click()
    await expect(caretaker.getByRole('dialog')).toBeHidden()
    const tasks = await kitRequest<{ rows: { id: string }[] }>(caretaker, '/api/records/storerooms.round/find', 'POST', { search: round })
    expect(tasks.rows).toHaveLength(2)
    await noSidewaysScroll(caretaker)
    // What renters pay is not for the caretaker.
    expect((await caretaker.request.get(`${origin}/api/reports/storerooms.late`)).status()).toBeGreaterThanOrEqual(403)
    await kitRequest(caretaker, '/api/records/storerooms.contract/find', 'POST', {}, 403)
  } finally { await desk.close(); await caretaker.close() }
})

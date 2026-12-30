import { expect, test, type Page, type TestInfo } from '@playwright/test'
import { create, inviteIntoKit, kitRequest, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN, actionTimeout: 12_000 })

const API = '/api/laundry'
type Order = { id: string; number: string; address: string; pieces: { tag: string }[] }
type Named = { id: string; name: string }
const addDays = (day: string, days: number) => new Date(Date.parse(day + 'T00:00:00Z') + days * 86_400_000).toISOString().slice(0, 10)
const dateOfCompany = async (page: Page) => (await kitRequest<{ today: string }>(page, API + '/orders')).today
const customer = (page: Page, name: string) => create(page, 'contacts.contact', { kind: 'PERSON', customer: true, name })
const price = (page: Page, name: string, startsOn: string) => create(page, 'laundry.rate', { name, service: 'WASH', unit: 'PIECE', startsOn, minimum: 0, price: 125 })
const order = (page: Page, rateId: string, more: object = {}) => kitRequest<Order>(page, API + '/orders', 'POST', {
  requestId: crypto.randomUUID(), lines: [{ rateId, count: 1, ...more }],
})
const kitOptions = (info: TestInfo) => info.project.name === 'phone'
  ? { ...info.project.use, viewport: { width: 390, height: 844 } }
  : info.project.use

test.beforeEach(async ({ page }, info) => {
  if (info.project.name === 'phone') await page.setViewportSize({ width: 390, height: 844 })
})

test('The counter tags two shirts, the floor packs them, and one is collected first', async ({ page, browser }, info) => {
  test.setTimeout(120_000)
  await page.goto('/')
  const counter = await inviteIntoKit(page, browser, kitOptions(info), 'Counter')
  const worker = await inviteIntoKit(page, browser, kitOptions(info), 'Laundry worker')
  const guest = await browser.newPage({ ...kitOptions(info), storageState: { cookies: [], origins: [] } })
  try {
    const shirt = unique('School shirt')
    await price(page, shirt, await dateOfCompany(page))
    await counter.goto('/laundry/take')
    await counter.getByLabel(/^Price and service/).selectOption({ label: `${shirt} · Wash · per piece · 125.00` })
    await counter.getByLabel(/^Number of pieces/).fill('2')
    await noSidewaysScroll(counter)
    await counter.getByRole('button', { name: 'Save order' }).click()
    await expect(counter.getByRole('heading', { name: 'Tags and collection' })).toBeVisible()
    const id = new URL(counter.url()).pathname.split('/').pop()!
    const saved = await kitRequest<Order>(counter, `${API}/orders/${id}`)
    await guest.goto(new URL(saved.address).pathname)
    await expect(guest.getByRole('status').filter({ hasText: 'In work' })).toBeVisible()
    await expect(guest.getByText(shirt)).toHaveCount(0)
    for (const { tag } of saved.pieces) {
      await worker.goto(`/laundry/scan?tag=${encodeURIComponent(tag)}`)
      for (const step of ['Sorted', 'Washed', 'Dried', 'Ironed', 'Checked', 'Packed'])
        await worker.getByRole('button', { name: 'Mark ' + step, exact: true }).click()
      await expect(worker.getByLabel('Rail or shelf')).toBeVisible()
      await worker.getByLabel('Rail or shelf').fill(unique('Shelf'))
      await worker.getByRole('button', { name: 'Put away' }).click()
      await noSidewaysScroll(worker)
    }
    await guest.reload()
    await expect(guest.getByRole('status').filter({ hasText: 'Ready' })).toBeVisible()
    await noSidewaysScroll(guest)
    await counter.reload()
    await counter.getByRole('button', { name: 'Hand out all' }).click()
    await expect(counter.getByText('Take payment before handing out laundry.')).toBeVisible()
    const [cash] = await kitRequest<Named[]>(counter, API + '/cash')
    await kitRequest(counter, `/api/accounting/running/laundry.ticket/${id}/payments`, 'POST', { requestId: crypto.randomUUID(), amount: 250, accountId: cash!.id, method: 'CASH' })
    await counter.getByLabel('Tags to hand out').fill(saved.pieces[0]!.tag)
    await counter.getByRole('button', { name: 'Hand out scanned pieces' }).click()
    await expect(counter.getByRole('region', { name: 'Laundry counter work' }).getByText('Part collected')).toBeVisible()
    await counter.getByRole('button', { name: 'Hand out all' }).click()
    await expect(counter.getByRole('region', { name: 'Laundry counter work' }).getByText('Collected', { exact: true })).toBeVisible()
    await noSidewaysScroll(counter)
  } finally {
    await Promise.all([counter, worker, guest].map((p) => p.context().close()))
  }
})

test('The customer books a weekly collection and the driver sees only assigned stops', async ({ page, browser }, info) => {
  test.setTimeout(120_000)
  await page.goto('/')
  const counter = await inviteIntoKit(page, browser, kitOptions(info), 'Counter')
  const driver = await inviteIntoKit(page, browser, kitOptions(info), 'Driver')
  const guest = await browser.newPage({ ...kitOptions(info), storageState: { cookies: [], origins: [] } })
  try {
    const name = unique('Guest house')
    const day = addDays(await dateOfCompany(page), 1)
    const label = unique('Lunchtime')
    const weekday = new Date(day + 'T00:00:00Z').getUTCDay() || 7
    const windowId = await create(page, 'laundry.window', { name: label, weekday, startsAt: '13:00', endsAt: '14:00', capacity: 1 })
    const setup = await kitRequest<{ bookingKey: string; company: string }>(page, API + '/settings')
    await guest.goto(`/laundry-book/${setup.company}/${setup.bookingKey}`)
    await guest.getByLabel('Show windows from').fill(day)
    await guest.getByLabel(/^Collection window/).selectOption(day + '/' + windowId)
    await guest.getByLabel(/^Your name/).fill(name)
    await guest.getByLabel(/^Collection address/).fill('7 River Road')
    await guest.getByLabel(/^Phone/).fill('01700002011')
    await guest.getByRole('checkbox', { name: 'Collect every week when the window is free' }).check()
    await noSidewaysScroll(guest)
    await guest.getByRole('button', { name: 'Book collection' }).click()
    await expect(guest.getByRole('heading', { name: 'Collection booked' })).toBeVisible()
    await driver.goto(`/laundry/drive?day=${day}`)
    // Sample data may have a round of its own on this day. Only a visit without a round must stay hidden.
    await expect(driver.getByLabel('Round date')).toHaveValue(day)
    await expect(driver.getByRole('main').getByRole('listitem').or(driver.getByText('There are no stops on this day.')).first()).toBeVisible()
    await expect(driver.getByRole('heading', { name })).toHaveCount(0)
    await kitRequest(driver, API + '/rounds', 'POST', { requestId: crypto.randomUUID(), day, driver: 'Nadia' }, 403)
    await counter.goto(`/laundry/rounds?day=${day}`)
    await counter.getByRole('button', { name: 'Add a round' }).click()
    const who = unique('Nadia')
    await counter.getByLabel('Driver name').fill(who)
    await counter.getByRole('dialog').getByRole('button', { name: 'Save' }).click()
    const stop = counter.getByRole('listitem').filter({ has: counter.getByRole('heading', { name }) })
    await stop.getByRole('button', { name: 'Choose round' }).click()
    await counter.getByRole('dialog').getByLabel('Round').selectOption({ label: (await counter.getByRole('dialog').getByLabel('Round').locator('option').filter({ hasText: who }).textContent())! })
    await counter.getByRole('dialog').getByRole('button', { name: 'Save' }).click()
    await expect(stop.getByText(who)).toBeVisible()
    await driver.reload()
    await expect(driver.getByRole('heading', { name })).toBeVisible()
    await noSidewaysScroll(driver)
  } finally {
    await Promise.all([counter, driver, guest].map((p) => p.context().close()))
  }
})

test('The floor checks care labels and the manager decides a damage claim', async ({ page, browser }, info) => {
  test.setTimeout(120_000)
  await page.goto('/')
  const manager = await inviteIntoKit(page, browser, kitOptions(info), 'Laundry manager')
  const worker = await inviteIntoKit(page, browser, kitOptions(info), 'Laundry worker')
  try {
    const coat = await price(page, unique('Lined coat'), await dateOfCompany(page))
    const saved = await order(manager, coat, { noTumble: true, maxHeat: 30, declaredValue: 500 })
    const tag = saved.pieces[0]!.tag
    const program = await create(manager, 'laundry.program', { name: unique('Tumble'), machine: unique('Dryer'), heat: 30, tumble: true })
    await kitRequest(worker, API + '/loads', 'POST', { requestId: crypto.randomUUID(), programId: program, tags: [tag] }, 422)
    await manager.goto(`/laundry/scan?tag=${encodeURIComponent(tag)}`)
    await manager.getByText('Open a claim', { exact: true }).click()
    await manager.getByLabel('What happened').fill('Seam split')
    await manager.getByRole('button', { name: 'Save claim' }).click()
    // The form empties once the claim is saved.
    await expect(manager.getByLabel('What happened')).toHaveValue('')
    const { rows } = await kitRequest<{ rows: { id: string }[] }>(manager, '/api/records/laundry.claim/find', 'POST', { search: tag })
    const id = rows[0]!.id
    await kitRequest(worker, `${API}/claims/${id}/decide`, 'POST', { decision: 'DECLINED', reason: 'Asked' }, 403)
    await manager.goto(`/r/laundry.claim/${id}`)
    const panel = manager.getByRole('region', { name: 'Claim decision' })
    await panel.getByLabel('Decision', { exact: true }).selectOption('DECLINED')
    await panel.getByLabel('Reason for the decision').fill('Damage was recorded at intake')
    await panel.getByRole('button', { name: 'Save decision' }).click()
    await expect(panel).toBeHidden()
    await noSidewaysScroll(manager)
  } finally {
    await Promise.all([manager, worker].map((p) => p.context().close()))
  }
})

test('The linen week crosses month end and the accountant posts one bill', async ({ page, browser }, info) => {
  test.setTimeout(120_000)
  await page.goto('/')
  const accountant = await inviteIntoKit(page, browser, kitOptions(info), 'Accountant')
  try {
    const contactId = await customer(page, unique('Hotel'))
    const today = await dateOfCompany(page)
    const current = today.slice(0, 7) + '-01'
    const last = addDays(current, -1)
    const id = await create(page, 'laundry.contract', { name: unique('Bath towels'), contactId, unit: 'PIECE', price: 30, rent: 5, rented: true, lossPrice: 100, startsOn: addDays(last, -14), openingStock: 20, weekday: 3 })
    await kitRequest(page, API + '/linen', 'POST', { contractId: id, onDate: last, dirty: 6, clean: 8, shrinkage: 2 })
    await kitRequest(page, API + '/linen', 'POST', { contractId: id, onDate: current, dirty: 7, clean: 9, shrinkage: 0 })
    await accountant.goto(`/r/laundry.contract/${id}`)
    await expect(accountant.getByRole('heading', { name: 'Linen at the customer' })).toBeVisible()
    await accountant.getByLabel('Month to bill').fill(last.slice(0, 7))
    await accountant.getByRole('button', { name: 'Post monthly bill' }).click()
    const bill = accountant.getByRole('link', { name: 'Bill for ' + last.slice(0, 7) })
    await expect(bill).toBeVisible()
    await accountant.getByRole('button', { name: 'Post monthly bill' }).click()
    await expect(bill).toHaveCount(1)
    await noSidewaysScroll(accountant)
    const invoice = (await bill.getAttribute('href'))!.split('/').pop()!
    const { record } = await kitRequest<{ record: { values: { total: string } } }>(accountant, `/api/records/accounting.invoice/${invoice}`)
    expect(Number(record.values.total)).toBe(480)
  } finally {
    await accountant.context().close()
  }
})

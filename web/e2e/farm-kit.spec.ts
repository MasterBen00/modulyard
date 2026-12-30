import { expect, test, type Page } from '@playwright/test'
import { create, dayAhead, inviteIntoKit, kitRequest, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN, actionTimeout: 12_000 })

const values = async (page: Page, type: string, id: string) => (await kitRequest<{ record: { values: Record<string, unknown> } }>(page, `/api/records/${type}/${id}`)).record.values
const stock = async (page: Page, item: string) => (await kitRequest<{ rows: { values: { quantity: unknown } }[] }>(page, '/api/records/inventory.lot/find', 'POST', { filters: [{ field: 'itemId', operator: 'is', value: item }] })).rows
async function goods(page: Page, name: string, cost: number, batches = false) {
  const unit = (await kitRequest<{ rows: { id: string }[] }>(page, '/api/records/catalogue.unit/find', 'POST', { size: 1 })).rows[0]!.id
  const id = await create(page, 'catalogue.item', { name, kind: 'GOODS', state: 'ACTIVE', unitId: unit, cost })
  if (batches) await create(page, 'inventory.item_rule', { itemId: id, tracking: 'BATCH', issueFirst: 'EXPIRING' })
  return id
}

test('From sowing to the page that a buyer sees', async ({ page, browser }, info) => {
  test.setTimeout(240_000)
  await page.goto('/')
  const origin = new URL(page.url()).origin
  const manager = await inviteIntoKit(page, browser, info.project.use, 'Farm manager')
  const worker = await inviteIntoKit(page, browser, info.project.use, 'Farm worker')
  const guest = await browser.newPage({ ...info.project.use, storageState: { cookies: [], origins: [] } })
  try {
    // The owner opens the pages for buyers.
    await page.goto('/farm/settings')
    await page.getByLabel(/^Each harvest has a page/).check()
    await page.getByLabel('Cost of one hour of work').fill('20')
    await page.getByLabel('A few words about your farm').fill('Come and see us on Saturdays.')
    await page.getByRole('button', { name: 'Save' }).click()
    await expect(page.getByText('Saved', { exact: true })).toBeVisible()

    // The manager sets up a field and a crop, and buys seed.
    const seedName = unique('Carrot seed')
    const seed = await goods(page, seedName, 3)
    const carrots = await goods(page, unique('Carrots'), 1, true)
    const store = (await kitRequest<{ warehouses: { id: string }[]; values: { warehouse: string | null } }>(page, '/api/farm/settings'))
    const supplier = await create(manager, 'contacts.contact', { name: unique('Seeds'), kind: 'ORGANISATION', supplier: true })
    const receipt = await create(manager, 'inventory.receipt', { contactId: supplier, warehouseId: store.values.warehouse ?? store.warehouses[0]!.id, date: dayAhead(-20), lines: [{ itemId: seed, quantity: 100, unitCost: 3 }] })
    await kitRequest(manager, `/api/records/inventory.receipt/${receipt}/actions/receive`, 'POST')
    const fieldName = unique('Long field')
    const field = await create(manager, 'farm.field', { name: fieldName, kind: 'FIELD', area: 2, owned: 'OWN' })
    const cropName = unique('Carrots')
    const crop = await create(manager, 'farm.crop', { name: cropName, itemId: carrots, days: 10, expected: 200, keepsDays: 20, about: 'Sweet and early.', steps: [{ day: 0, kind: 'SOW', text: 'Sow in rows', itemId: seed, perArea: 5 }, { day: 40, kind: 'WEED', text: 'Weed the rows' }] })
    const planting = await create(manager, 'farm.planting', { fieldId: field, cropId: crop, area: 1, sowOn: dayAhead(-10) })

    // It is sown. The seed leaves the stock when the work is done.
    await manager.goto(`${origin}/r/farm.planting/${planting}`)
    await manager.getByRole('button', { name: 'It is sown' }).click()
    await manager.getByRole('dialog').getByLabel('Sown on').fill(dayAhead(-10))
    await manager.getByRole('dialog').getByRole('button', { name: 'Save' }).click()
    await expect(manager.getByRole('button', { name: 'Harvest', exact: true })).toBeVisible()
    await noSidewaysScroll(manager)
    await worker.goto(`${origin}/farm/today`)
    const line = worker.getByRole('region', { name: 'To do' }).getByRole('listitem').filter({ hasText: fieldName })
    await line.getByRole('button', { name: 'Done: Sow in rows' }).click()
    const work = worker.getByRole('dialog')
    await expect(work.getByLabel(/^How much/)).toHaveValue('5')
    await work.getByLabel('Hours of work').fill('two')
    await work.getByRole('button', { name: 'It is done' }).click()
    await expect(work).toBeVisible()
    await work.getByLabel('Hours of work').fill('1,5')
    await work.getByRole('button', { name: 'It is done' }).click()
    await expect(work).toBeHidden()
    await expect(line).toHaveCount(0)
    await noSidewaysScroll(worker)
    await worker.screenshot({ path: info.outputPath('today.png'), fullPage: true })

    // The worker brings it in, and buyers see where it grew.
    await worker.goto(`${origin}/r/farm.planting/${planting}`)
    await worker.getByRole('button', { name: 'Harvest', exact: true }).click()
    const harvest = worker.getByRole('dialog')
    await harvest.getByRole('button', { name: 'Bring it in' }).click()
    await expect(harvest).toBeVisible()
    await harvest.getByLabel(/^How much/).fill('180')
    await harvest.getByLabel('Quality').fill('First class')
    await harvest.getByLabel(/^This was the last of it/).check()
    await harvest.getByRole('button', { name: 'Bring it in' }).click()
    await expect(harvest).toBeHidden()
    await expect.poll(async () => (await values(manager, 'farm.planting', planting)).state).toBe('DONE')
    expect(await stock(manager, carrots)).toHaveLength(1)
    const [reaped] = (await kitRequest<{ harvests: { id: string; page: string }[] }>(manager, `/api/farm/plantings/${planting}`)).harvests
    // Five of seed for 3 each.
    expect(Number((await values(manager, 'farm.harvest', reaped!.id)).value)).toBe(15)
    await manager.goto(`${origin}/r/farm.harvest/${reaped!.id}`)
    await expect(manager.getByRole('link', { name: 'Page for buyers' })).toBeVisible()
    await noSidewaysScroll(manager)
    await guest.goto(origin + new URL(reaped!.page).pathname)
    await expect(guest.getByRole('heading', { level: 1, name: cropName })).toBeVisible()
    await expect(guest.getByText(fieldName)).toBeVisible()
    await expect(guest.getByText('Sown or planted')).toBeVisible()
    await expect(guest.getByText('Come and see us on Saturdays.')).toBeVisible()
    await expect(guest.getByText(seedName)).toHaveCount(0)
    await noSidewaysScroll(guest)
    await guest.screenshot({ path: info.outputPath('buyer.png'), fullPage: true })

    // The year of the field shows it, and half of the field is free.
    await manager.goto(`${origin}/farm/year?year=${dayAhead(-10).slice(0, 4)}`)
    const place = manager.getByRole('region', { name: fieldName })
    await expect(place.getByRole('link', { name: new RegExp(cropName) })).toBeVisible()
    await expect(place.getByText(/2 ha free today/)).toBeVisible()
    await noSidewaysScroll(manager)
    await manager.screenshot({ path: info.outputPath('year.png'), fullPage: true })
  } finally { for (const p of [manager, worker, guest]) await p.close() }
})

test('A cow is treated, her milk is kept apart, and a calf is born', async ({ page, browser }, info) => {
  test.setTimeout(180_000)
  await page.goto('/')
  const origin = new URL(page.url()).origin
  const keeper = await inviteIntoKit(page, browser, info.project.use, 'Animal keeper')
  try {
    const milk = await goods(page, unique('Milk'), 0.5)
    const group = unique('Cows')
    const herd = await create(page, 'farm.herd', { name: group, species: 'CATTLE', purpose: 'MILK', eachAnimal: true, itemId: milk })
    const medicine = await create(page, 'farm.product', { name: unique('Udder cure'), kind: 'MEDICINE', milkDays: 4, meatDays: 10, dose: '1 tube' })
    const tag = unique('C')
    const cow = await create(keeper, 'farm.animal', { tag, name: 'Bella', herdId: herd, sex: 'FEMALE', origin: 'BORN', bornOn: dayAhead(-1200) })
    await create(keeper, 'farm.animal', { tag: unique('C'), herdId: herd, sex: 'FEMALE', origin: 'BORN', bornOn: dayAhead(-1100) })
    await create(keeper, 'farm.treatment', { animalId: cow, productId: medicine, givenOn: dayAhead(0), days: 1, reason: 'Sore udder' })

    // Milk goes into the stock only when hers was kept apart.
    await keeper.goto(`${origin}/r/farm.herd/${herd}`)
    await expect(keeper.getByText(/^Keep apart:/)).toBeVisible()
    await keeper.getByRole('region', { name: 'Now' }).getByRole('button', { name: /^Add / }).click()
    const dialog = keeper.getByRole('dialog')
    await dialog.getByLabel(/^Into the stock/).fill('20')
    await dialog.getByRole('button', { name: 'Save' }).click()
    await expect(dialog).toBeVisible()
    await dialog.getByLabel(/^What these animals gave is not in it/).check()
    await dialog.getByRole('button', { name: 'Save' }).click()
    await expect(dialog).toBeHidden()
    await noSidewaysScroll(keeper)
    await keeper.screenshot({ path: info.outputPath('herd.png'), fullPage: true })

    // She is weighed, and gives birth. The calf has a card and a mother.
    await keeper.goto(`${origin}/r/farm.animal/${cow}`)
    await keeper.getByRole('button', { name: 'Write down' }).click()
    await dialog.getByLabel(/^Weight/).fill('612,5')
    await dialog.getByRole('button', { name: 'Save' }).click()
    await expect(dialog).toBeHidden()
    await expect.poll(async () => Number((await values(keeper, 'farm.animal', cow)).weight)).toBe(612.5)
    await keeper.getByRole('button', { name: 'Birth' }).click()
    const calf = unique('K')
    await dialog.getByLabel('Ear tag').fill(calf)
    await dialog.getByRole('button', { name: 'Save' }).click()
    await expect(dialog).toBeHidden()
    await expect(keeper.getByRole('region', { name: 'Family' }).getByRole('link', { name: calf })).toBeVisible()
    await noSidewaysScroll(keeper)
    await keeper.screenshot({ path: info.outputPath('animal.png'), fullPage: true })
  } finally { await keeper.close() }
})

test('A farm worker sees the work, but not the money or the settings', async ({ page, browser }, info) => {
  await page.goto('/')
  const origin = new URL(page.url()).origin
  const worker = await inviteIntoKit(page, browser, info.project.use, 'Farm worker')
  try {
    await worker.goto(`${origin}/farm/today`)
    await expect(worker.getByRole('heading', { name: 'Farm today' })).toBeVisible()
    await noSidewaysScroll(worker)
    expect((await worker.request.get(`${origin}/api/farm/settings`)).status()).toBe(403)
    expect((await worker.request.get(`${origin}/api/reports/farm.crops?from=2026-01-01&to=2026-12-31`)).status()).toBeGreaterThanOrEqual(403)
    const plantings = (await kitRequest<{ rows: { id: string }[] }>(worker, '/api/records/farm.planting/find', 'POST', { size: 1 })).rows
    if (plantings[0]) expect((await kitRequest<{ total: unknown; canMoney: boolean }>(worker, `/api/farm/plantings/${plantings[0].id}`)).canMoney).toBe(false)
  } finally { await worker.close() }
})

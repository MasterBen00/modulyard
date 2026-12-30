import { expect, test, type Page } from '@playwright/test'
import { change, create, inviteIntoKit, kitRequest, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN, actionTimeout: 12_000 })

const PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==', 'base64')
const values = async (page: Page, type: string, id: string) => (await kitRequest<{ record: { values: Record<string, unknown> } }>(page, `/api/records/${type}/${id}`)).record.values
async function sign(page: Page) {
  const pad = page.getByRole('img', { name: 'Sign here' })
  await pad.scrollIntoViewIfNeeded()
  const box = (await pad.boundingBox())!
  await page.mouse.move(box.x + 30, box.y + 60)
  await page.mouse.down()
  await page.mouse.move(box.x + 120, box.y + 90, { steps: 4 })
  await page.mouse.up()
}

test('From booking online to the lift, a yes with photos, and the car back', async ({ page, browser }, info) => {
  test.setTimeout(240_000)
  await page.goto('/')
  const origin = new URL(page.url()).origin
  const manager = await inviteIntoKit(page, browser, info.project.use, 'Workshop manager')
  const desk = await inviteIntoKit(page, browser, info.project.use, 'Service desk')
  const mechanic = await inviteIntoKit(page, browser, info.project.use, 'Mechanic')
  const guest = await browser.newPage({ ...info.project.use, storageState: { cookies: [], origins: [] } })
  try {
    // The owner opens the page for booking, every day of the week.
    await page.goto('/garage/settings')
    await page.getByLabel(/^Customers book a visit themselves/).check()
    for (const d of ['Saturday', 'Sunday']) await page.getByLabel(d).check()
    await page.getByLabel('Closed on').fill('')
    await page.getByLabel('Hours between booking and visit').fill('0')
    await page.getByLabel('Offer a courtesy car').check()
    await page.getByLabel('What drivers agree to').fill('Drive with care.')
    await page.getByRole('button', { name: 'Save' }).click()
    await expect(page.getByRole('link', { name: 'Open it' })).toBeVisible()
    const { page: book } = await kitRequest<{ page: string }>(page, '/api/garage/settings')

    // The manager sets up what the workshop works with.
    const kind = unique('Van')
    const kindId = await create(page, 'repairs.kind', { name: kind, plate: true, meter: 'DISTANCE', open: true })
    const service = unique('Yearly service')
    await create(manager, 'repairs.fault', { name: service, kindId, price: 120, minutes: 90, open: true })
    const pads = unique('New brake pads')
    await create(manager, 'repairs.fault', { name: pads, kindId, price: 80, minutes: 60, open: true })
    const lift = unique('Lift')
    await create(manager, 'garage.bay', { name: lift, kind: 'LIFT', online: true, place: 90 })
    const sheet = await create(manager, 'garage.sheet', { name: unique('Van check'), lines: [{ area: 'Tyres', text: 'Front left', unit: 'mm', amber: 3, red: 1.6 }, { area: 'Brakes', text: 'Pads in front', unit: 'mm', amber: 4, red: 2 }, { area: 'Around the car', text: 'Lights' }] })
    const ours = unique('Loan Van')
    const oursId = await create(manager, 'garage.courtesy', { name: ours, plate: unique('LV'), meter: 500, fuelNow: 8, dayPrice: 0, freeDistance: 100, distancePrice: 0.5, fuelPrice: 7 })

    // A customer chooses the work, a free time and a car to drive.
    await guest.goto(origin + new URL(book).pathname)
    await expect(guest.getByRole('heading', { name: 'Book a visit', level: 1 })).toBeVisible()
    if (await guest.getByRole('radiogroup', { name: 'Kind' }).count()) await guest.getByRole('radiogroup', { name: 'Kind' }).getByText(kind).click()
    await guest.getByRole('checkbox', { name: new RegExp(service) }).check()
    await guest.getByRole('radiogroup', { name: 'Day' }).getByRole('radio').nth(3).click()
    await guest.getByRole('radiogroup', { name: 'Time' }).getByRole('radio').first().click()
    await guest.getByLabel(/^I need a car/).check()
    const plate = unique('VAN').toUpperCase()
    await guest.getByLabel(/^Number plate/).fill(plate)
    await guest.getByLabel('Brand').fill('Nova')
    await guest.getByLabel(/^Your name/).fill('Ada Driver')
    await guest.getByRole('button', { name: 'Book the visit' }).click()
    await expect(guest.getByText('Enter a complete email address.')).toBeVisible()
    await guest.getByLabel(/^Email/).fill(`${unique('ada').replace(' ', '-').toLowerCase()}@example.test`)
    await guest.getByLabel(/may keep these details/).check()
    await noSidewaysScroll(guest)
    await guest.screenshot({ path: info.outputPath('book.png'), fullPage: true })
    await guest.getByRole('button', { name: 'Book the visit' }).click()
    await expect(guest.getByRole('heading', { name: /^See you on/ })).toBeVisible()
    await expect(guest.getByText('One of our cars is ready for you.')).toBeVisible()
    const [car] = (await kitRequest<{ rows: { id: string }[] }>(desk, '/api/records/repairs.device/find', 'POST', { search: plate })).rows
    const [job] = (await kitRequest<{ rows: { id: string; values: { number: string } }[] }>(desk, '/api/records/repairs.job/find', 'POST', { filters: [{ field: 'deviceId', operator: 'is', value: car!.id }] })).rows

    // The desk sees it on the plan, and moves it to another hour of the same day.
    const { slots } = await kitRequest<{ slots: { startsAt: string }[] }>(desk, `/api/garage/jobs/${job!.id}`)
    const { me: { company } } = await kitRequest<{ me: { company: { timeZone: string } } }>(page, '/api/auth/start')
    const day = new Intl.DateTimeFormat('en-CA', { timeZone: company.timeZone }).format(new Date(slots[0]!.startsAt))
    await desk.goto(`${origin}/garage/plan?day=${day}`)
    await desk.getByRole('region', { name: 'Lifts' }).getByRole('button', { name: new RegExp(plate) }).click()
    const dialog = desk.getByRole('dialog')
    await dialog.getByLabel('Lift or place').selectOption({ label: lift })
    await dialog.getByLabel('Begins at').fill(`${day}T13:00`)
    await dialog.getByRole('button', { name: 'Plan it' }).click()
    await expect(dialog).toBeHidden()
    await noSidewaysScroll(desk)
    await desk.screenshot({ path: info.outputPath('plan.png'), fullPage: true })

    // The van comes, and drives away in our car while it stays.
    // It gets our own car: a car from another run may have less in the tank already.
    const [promised] = (await kitRequest<{ rows: { id: string }[] }>(desk, '/api/records/garage.drive/find', 'POST', { filters: [{ field: 'jobId', operator: 'is', value: job!.id }] })).rows
    await change(desk, 'garage.drive', promised!.id, { courtesyId: oursId })
    await kitRequest(desk, `/api/records/repairs.job/${job!.id}/actions/arrive`, 'POST')
    await desk.goto(`${origin}/r/repairs.job/${job!.id}`)
    const panel = desk.getByRole('region', { name: 'Car workshop' })
    await panel.getByRole('link', { name: new RegExp(`^${ours}`) }).click()
    await desk.getByRole('button', { name: 'Hand it over' }).click()
    const over = desk.getByRole('dialog')
    await over.getByLabel(/^Number of the licence/).fill('L-77-88')
    await over.getByRole('button', { name: 'Hand over' }).click()
    await expect(over.getByText('Look at the licence first.')).toBeVisible()
    await over.getByLabel(/^I saw the licence/).check()
    await sign(desk)
    await over.getByRole('button', { name: 'Hand over' }).click()
    await expect(desk.getByRole('button', { name: 'Take it back' })).toBeVisible()
    const drive = desk.url().split('/').pop()!

    // The mechanic checks it with a phone.
    const { id: check } = await kitRequest<{ id: string }>(mechanic, '/api/garage/checks', 'POST', { job: job!.id, sheet })
    await mechanic.goto(`${origin}/garage/check/${check}`)
    await mechanic.getByLabel('Front left, mm').fill('2,5')
    await mechanic.getByLabel('Front left, price').fill('90')
    const brakes = mechanic.getByRole('listitem', { name: 'Pads in front' })
    await brakes.getByLabel('Pads in front, mm').fill('1.5')
    await expect(brakes.getByRole('radio', { name: 'Now' })).toBeChecked()
    await brakes.getByLabel('Pads in front, work').selectOption({ label: pads })
    await expect(brakes.getByLabel('Pads in front, price')).toHaveValue('80')
    await brakes.locator('input[type=file]').setInputFiles({ name: 'pads.png', mimeType: 'image/png', buffer: PNG })
    await expect(brakes.getByRole('img', { name: 'Photo of this line' })).toBeVisible()
    await mechanic.getByRole('listitem', { name: 'Lights' }).getByRole('radio', { name: 'Good' }).click()
    await expect(mechanic.getByText('Everything was looked at.')).toBeVisible()
    await noSidewaysScroll(mechanic)
    await mechanic.screenshot({ path: info.outputPath('check.png'), fullPage: true })
    await mechanic.getByRole('button', { name: 'Finish the check' }).click()
    await expect(mechanic.getByText('Waits for the owner')).toBeVisible()

    // The owner sees the photo, says yes to one and later to the other.
    const { page: address } = await kitRequest<{ page: string }>(desk, `/api/garage/jobs/${job!.id}`)
    await guest.goto(origin + new URL(address).pathname)
    const worn = guest.getByRole('article', { name: 'Pads in front' })
    await expect(worn.getByRole('img')).toBeVisible()
    await worn.getByText('Yes, do it').click()
    await expect(guest.getByRole('button', { name: 'Choose for 1 more' })).toBeDisabled()
    await guest.getByRole('article', { name: 'Front left' }).getByText('Remind me later').click()
    await guest.getByLabel(/^Your name/).fill('Ada Driver')
    await guest.getByLabel(/^I may decide/).check()
    await noSidewaysScroll(guest)
    await guest.screenshot({ path: info.outputPath('answer.png'), fullPage: true })
    await guest.getByRole('button', { name: 'Send my answer' }).click()
    await expect(guest.getByText('Answered by Ada Driver. Thank you!')).toBeVisible()
    await expect.poll(async () => Number((await values(desk, 'repairs.job', job!.id)).total)).toBe(200)
    await expect(guest.getByRole('region', { name: 'For later' }).getByText('Front left')).toBeVisible()

    // Our car comes back with less in the tank, and it goes on the bill.
    await desk.goto(`${origin}/r/garage.drive/${drive}`)
    await desk.getByRole('button', { name: 'Take it back' }).click()
    const meter = Number((await values(desk, 'garage.drive', drive)).meterOut)
    await desk.getByRole('dialog').getByLabel(/^Meter/).fill(String(meter + 20))
    await desk.getByRole('dialog').getByLabel('Fuel').selectOption('6')
    await desk.getByRole('dialog').getByRole('button', { name: 'It is back' }).click()
    await expect.poll(async () => (await values(desk, 'garage.drive', drive)).state).toBe('BACK')
    // Two eighths of the tank for 7 each.
    expect(Number((await values(desk, 'garage.drive', drive)).total)).toBe(14)
    await noSidewaysScroll(desk)
  } finally {
    for (const p of [manager, desk, mechanic, guest]) await p.close()
  }
})

test('A mechanic sees the cars, but not the money or the settings', async ({ page, browser }, info) => {
  await page.goto('/')
  const origin = new URL(page.url()).origin
  const mechanic = await inviteIntoKit(page, browser, info.project.use, 'Mechanic')
  try {
    await mechanic.goto(`${origin}/garage/today`)
    await expect(mechanic.getByRole('heading', { name: 'Workshop today' })).toBeVisible()
    await noSidewaysScroll(mechanic)
    expect((await mechanic.request.get(`${origin}/api/garage/settings`)).status()).toBe(403)
    expect((await mechanic.request.get(`${origin}/api/reports/garage.checks?from=2026-01-01&to=2026-12-31`)).status()).toBeGreaterThanOrEqual(403)
    await mechanic.goto(`${origin}/garage/plan`)
    await expect(mechanic.getByRole('heading', { name: 'Plan of the lifts' })).toBeVisible()
    await noSidewaysScroll(mechanic)
  } finally { await mechanic.close() }
})

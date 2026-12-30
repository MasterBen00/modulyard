import { expect, test, type Page } from '@playwright/test'
import { create, dayAhead, kitRequest, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })
// One connection of a kind for the company, so these run one after another. Each page is also measured at phone width.
test.describe.configure({ mode: 'serial' })
test.beforeEach(({ isMobile }) => test.skip(isMobile))

type Rows = { rows: { id: string; values: Record<string, unknown> }[] }
const find = (page: Page, type: string, filters: object[] = []) => kitRequest<Rows>(page, `/api/records/${type}/find`, 'POST', { filters })

async function connect(page: Page, connector: string, signIn = false) {
  await page.goto('/')
  const { connections } = await kitRequest<{ connections: { connector: string }[] }>(page, '/api/connections')
  if (connections.some((c) => c.connector === connector)) return
  const { id } = await kitRequest<{ id: string }>(page, '/api/connections', 'POST', { connector, settings: { account: 'a', key: 'k' } })
  if (!signIn) return
  const { url } = await kitRequest<{ url: string }>(page, `/api/connections/${id}/sign-in`, 'POST')
  await kitRequest(page, '/api/connections/signed-in', 'POST', { state: new URL(url).searchParams.get('state'), code: 'practice' })
}
async function onPhone(page: Page) {
  const size = page.viewportSize()!
  await page.setViewportSize({ width: 375, height: 812 })
  await noSidewaysScroll(page)
  await page.setViewportSize(size)
}

test('the till sends an amount to the card reader, and a refused card can try again', async ({ page }) => {
  test.setTimeout(120_000)
  await connect(page, 'fake-terminal')
  const old = (await find(page, 'pos.method')).rows.find((m) => m.values.kind === 'CARD')!
  const way = unique('Reader card')
  // Last in the list, so cash stays the first choice of every till.
  await create(page, 'pos.method', { name: way, kind: 'CARD', accountId: old.values.accountId, onReader: true, place: 999 })
  const cashAccount = (await find(page, 'pos.till')).rows[0]!.values.accountId
  const till = unique('Reader till')
  await create(page, 'pos.till', { name: till, code: Math.random().toString(36).slice(2, 7).toUpperCase().padEnd(5, 'X'), accountId: cashAccount })
  const cashier = unique('Nila')
  await create(page, 'pos.cashier', { name: cashier, manager: true })
  const unit = await create(page, 'catalogue.unit', { name: unique('Piece'), symbol: 'pc' })
  const codes = [String(Math.floor(1e11 + Math.random() * 4e11)), String(Math.floor(5e11 + Math.random() * 4e11))]
  await create(page, 'catalogue.item', { name: unique('Lamp'), kind: 'SERVICE', state: 'ACTIVE', unitId: unit, barcode: codes[0], salesPrice: 25 })
  await create(page, 'catalogue.item', { name: unique('Odd lamp'), kind: 'SERVICE', state: 'ACTIVE', unitId: unit, barcode: codes[1], salesPrice: 10.13 })

  // One reader stands beside one till. An earlier run may have left it at another.
  const { tills } = await kitRequest<{ tills: { id: string; reader: string | null }[] }>(page, '/api/pos/settings/readers')
  for (const t of tills.filter((t) => t.reader === 'front')) await kitRequest(page, `/api/pos/settings/readers/${t.id}`, 'PUT', { reader: null })
  const second = unique('Second till')
  await create(page, 'pos.till', { name: second, code: Math.random().toString(36).slice(2, 7).toUpperCase().padEnd(5, 'X'), accountId: cashAccount })
  await page.goto('/pos/settings')
  await page.getByLabel(till).selectOption({ label: 'Practice reader' })
  await expect(page.getByText('Saved', { exact: true }).first()).toBeVisible()
  await page.getByLabel(second).selectOption({ label: 'Practice reader' })
  await expect(page.getByText('Another till uses this reader.', { exact: true })).toBeVisible()
  await expect(page.getByLabel(second)).toHaveValue('')
  await onPhone(page)
  await page.getByRole('button', { name: `Set a PIN for ${cashier}` }).click()
  await page.getByRole('dialog').getByLabel('PIN', { exact: true }).fill('8264')
  await page.getByRole('dialog').getByRole('button', { name: 'Save' }).click()
  await expect(page.getByRole('button', { name: `New PIN for ${cashier}` })).toBeVisible()

  await page.goto('/till')
  await page.getByLabel('Till', { exact: true }).selectOption({ label: till })
  await page.getByLabel('Cashier').selectOption({ label: cashier })
  await page.getByLabel('Cash in the drawer now').fill('100')
  await page.getByLabel('PIN', { exact: true }).fill('8264')
  // The list of items is slow here. What is scanned before it came must not get lost.
  await page.route('**/api/pos/items?*', async (route) => { await new Promise((done) => setTimeout(done, 1500)); await route.continue() })
  await page.getByRole('button', { name: 'Open', exact: true }).click()
  const pay = async (code: string) => {
    await page.getByLabel('Scan or search').fill(code)
    await page.keyboard.press('Enter')
    await page.getByRole('region', { name: 'Bill' }).getByRole('button', { name: 'Pay', exact: true }).click()
    await page.getByRole('dialog').getByRole('button', { name: way }).click()
    await page.getByRole('dialog').getByRole('button', { name: 'Send to the card reader' }).click()
  }
  const dialog = page.getByRole('dialog')
  await pay(codes[0]!)
  await dialog.getByRole('button', { name: 'Next sale' }).or(dialog.getByRole('button', { name: 'Finish the sale' })).click()
  const next = dialog.getByRole('button', { name: 'Next sale' })
  if (await next.isVisible()) await next.click()
  await expect(dialog).toHaveCount(0)

  await pay(codes[1]!)
  await expect(dialog.getByText('Your card was declined.')).toBeVisible()
  await onPhone(page)
  await dialog.getByRole('button', { name: 'Try again' }).click()
  await expect(dialog.getByText('Your card was declined.')).toBeVisible()
  await dialog.getByRole('button', { name: 'Pay another way' }).click()
  await expect(dialog.getByRole('button', { name: 'Send to the card reader' })).toBeVisible()

  await page.goto('/r/pos.card_payment')
  await expect(page.getByRole('main').getByText('25.00').first()).toBeVisible()
  await onPhone(page)
})

test('orders of a marketplace come in, and stock is compared', async ({ page }) => {
  test.setTimeout(90_000)
  await connect(page, 'fake-marketplace', true)
  await page.goto('/sales/marketplace')
  await onPhone(page)
  const settings = page.getByRole('form', { name: 'Settings' })
  if (await settings.or(page.getByText(/^Orders come in for/)).first().waitFor().then(() => settings.isVisible())) {
    const buyers = unique('Marketplace buyers')
    await create(page, 'contacts.contact', { name: buyers, kind: 'ORGANISATION', customer: true })
    await settings.getByLabel('Customer for these orders').fill(buyers)
    await page.getByRole('option', { name: buyers }).click()
    await settings.getByLabel('Orders since').fill(dayAhead(-30))
    await settings.getByRole('button', { name: 'Switch it on' }).click()
  }
  await expect(page.getByText(/^Orders come in for/)).toBeVisible()
  await page.getByRole('button', { name: 'Look now' }).click()
  await expect(async () => {
    await page.reload()
    await expect(page.getByRole('region', { name: 'Orders' }).getByText('P-1002').first()).toBeVisible({ timeout: 2_000 })
  }).toPass({ timeout: 40_000 })
  await page.getByRole('button', { name: 'Compare now' }).click()
  await expect(page.getByRole('region', { name: 'Stock on both sides' }).getByText('UNKNOWN-9')).toBeVisible()
  await onPhone(page)
})

test('a parcel is booked with a courier and gets its label', async ({ page }) => {
  test.setTimeout(90_000)
  await connect(page, 'fake-courier')
  const job = await create(page, 'delivery.job', { recipient: unique('Rima Das'), address: 'House 1, Road 2, Banani', weight: 2 })
  await page.goto(`/r/delivery.job/${job}`)
  await page.getByRole('button', { name: 'Book with a label' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('Town').fill('Dhaka')
  await dialog.getByLabel('Postcode').fill('1213')
  await dialog.getByLabel('Country, two letters').fill('BD')
  await dialog.getByRole('button', { name: 'Get prices' }).click()
  await dialog.getByRole('radio', { name: /Practice Express/ }).check()
  await onPhone(page)
  await dialog.getByLabel(/^What 14\.90 USD is in/).fill('1800')
  await dialog.getByRole('button', { name: 'Buy the label' }).click()
  await expect(dialog).toHaveCount(0)
  const courier = page.getByRole('region', { name: 'Courier' })
  await expect(courier.getByRole('link', { name: 'Print the label' })).toBeVisible({ timeout: 30_000 })
  await onPhone(page)
  await courier.getByRole('button', { name: 'Ask how it is doing' }).click()
  await expect(courier.getByText('On its way')).toBeVisible({ timeout: 30_000 })
})

test('lines of the bank come in by themselves', async ({ page }) => {
  test.setTimeout(120_000)
  await connect(page, 'fake-bank')
  await page.goto('/accounting/bank')
  const box = page.getByRole('region', { name: 'Bank connection' })
  await box.getByRole('button', { name: /^(Choose the bank account|Change)$/ }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('Account at the bank').selectOption({ index: 0 })
  await onPhone(page)
  await dialog.getByRole('button', { name: 'Bring in lines' }).click()
  await expect(dialog).toHaveCount(0)
  await expect(page.getByRole('main').getByText('Practice customer pays').first()).toBeVisible({ timeout: 40_000 })
  await expect(box.getByText(/^Last read/)).toBeVisible({ timeout: 40_000 })
  await onPhone(page)
})

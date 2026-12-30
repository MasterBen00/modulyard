import { expect, test, type Page } from '@playwright/test'
import { create, emailedLink, noSidewaysScroll, SIGNED_IN, unique } from './help'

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

async function openTill(page: Page, tillId: string, cashier: string) {
  await page.getByLabel('Till', { exact: true }).selectOption(tillId)
  await page.getByLabel('Cashier').selectOption({ label: cashier })
  await page.getByLabel('Cash in the drawer now').fill('100')
  await page.getByLabel('PIN', { exact: true }).fill('1973')
  await page.getByRole('button', { name: 'Open', exact: true }).click()
  await expect(page.getByLabel('Scan or search')).toBeVisible()
}

async function showBill(page: Page) {
  const button = page.getByRole('button', { name: /^Bill, / })
  if (await button.isVisible()) await button.click()
}

test('Retail publishes and sells offline, returns across stores, and reviews a shift difference', async ({ page, browser }, info) => {
  test.setTimeout(150_000)
  await page.goto('/')
  const { roles } = await request<{ roles: { id: string; name: string }[] }>(page, '/api/roles')
  const colleagues: Page[] = []
  try {
    for (const name of ['Cashier', 'Shop manager', 'Accountant']) {
      const role = roles.find((entry) => entry.name === name)
      expect(role, `Retail includes ${name}`).toBeDefined()
      const email = `${unique('retail').replace(' ', '-')}@example.test`
      await request(page, '/api/invitations', 'POST', { email, roleId: role!.id })
      const link = await emailedLink(email)
      const colleague = await browser.newPage({ ...info.project.use, storageState: { cookies: [], origins: [] } })
      colleagues.push(colleague)
      await colleague.goto(link)
      await request(colleague, '/api/auth/start')
      await request(colleague, '/api/auth/invitation/accept', 'POST', { token: new URL(link).hash.slice(1), name, password: 'test-retail-Example-2026!' })
      await colleague.goto(new URL('/', page.url()).href)
    }
    const [cashier, manager, accountant] = colleagues as [Page, Page, Page]
    const cashierName = unique('Till cashier')
    const managerName = unique('Till manager')
    const cashierId = await create(page, 'pos.cashier', { name: cashierName })
    const managerId = await create(page, 'pos.cashier', { name: managerName, manager: true })
    await request(page, `/api/pos/cashiers/${cashierId}/pin`, 'PUT', { pin: '1973' })
    await request(page, `/api/pos/cashiers/${managerId}/pin`, 'PUT', { pin: '8264' })

    const { tills } = await request<{ tills: { id: string }[] }>(page, '/api/pos/start')
    const { record } = await request<{ record: { values: { accountId: string } } }>(page, `/api/records/pos.till/${tills[0]!.id}`)
    const stockrooms: string[] = []
    const shopRules: string[] = []
    const shopNames: string[] = []
    const tillIds: string[] = []
    const tillCodes: string[] = []
    for (const direction of ['East', 'West']) {
      const branchName = unique(direction)
      const branch = await create(page, 'organisation.branch', { name: branchName })
      const warehouse = await create(page, 'inventory.warehouse', { name: unique(`${direction} stock`), branchId: branch })
      const rules = await create(page, 'pos.shop_rules', { name: unique(`${direction} rules`), returnsByManagers: 'NO' })
      const name = unique(`${direction} till`)
      const code = direction[0] + Math.random().toString(36).slice(2, 7).toUpperCase().padEnd(5, 'X')
      const tillId = await create(page, 'pos.till', { name, code, accountId: record.values.accountId, branchId: branch, warehouseId: warehouse, rulesId: rules })
      stockrooms.push(warehouse)
      shopRules.push(rules)
      shopNames.push(branchName)
      tillIds.push(tillId)
      tillCodes.push(code)
    }

    const supplier = await create(page, 'contacts.contact', { name: unique('Retail supplier'), kind: 'ORGANISATION', supplier: true })
    const unit = await create(page, 'catalogue.unit', { name: unique('Each'), symbol: 'ea', decimals: 0 })
    const name = unique('Retail coffee')
    const code = String(Math.floor(1e11 + Math.random() * 8e11))
    const item = await create(page, 'catalogue.item', { name, barcode: code, kind: 'GOODS', state: 'ACTIVE', unitId: unit, cost: 4, salesPrice: 10 })
    const incoming = await create(page, 'inventory.receipt', { contactId: supplier, warehouseId: stockrooms[0], lines: [{ itemId: item, quantity: 4, cost: 4 }] })
    await request(page, `/api/records/inventory.receipt/${incoming}/actions/receive`, 'POST', {})
    const assortmentName = unique('Retail assortment')
    const release = await create(page, 'pos.assortment', { name: assortmentName, shops: shopRules.map((rulesId) => ({ rulesId })), items: [{ itemId: item }] })
    await request(manager, `/api/records/pos.assortment/${release}/actions/review`, 'POST', {})
    await request(manager, `/api/records/pos.assortment/${release}/actions/publish`, 'POST', {})

    const base = new URL(page.url()).origin
    const dialog = cashier.getByRole('dialog')
    const bill = cashier.getByRole('region', { name: 'Bill' })
    await cashier.goto(`${base}/till`)
    await openTill(cashier, tillIds[0]!, cashierName)
    await expect(cashier.getByText(`Assortment · ${assortmentName}`)).toBeVisible()
    await expect(cashier.getByTitle('This till also opens without a connection.')).toBeVisible()
    const eastShift = (await request<{ tills: { id: string; shift: { id: string } }[] }>(manager, '/api/pos/start')).tills.find((till) => till.id === tillIds[0])!.shift.id
    await cashier.context().setOffline(true)
    await cashier.reload()
    await expect(cashier.getByText('Offline', { exact: true })).toBeVisible()
    await cashier.getByLabel('Scan or search').fill(`2*${code}`)
    await cashier.keyboard.press('Enter')
    await showBill(cashier)
    await bill.getByRole('button', { name: 'Pay', exact: true }).click()
    await dialog.getByRole('button', { name: 'Finish the sale' }).click()
    const receiptNumber = `${tillCodes[0]}-1-0001`
    await expect(dialog.getByText(receiptNumber, { exact: true })).toBeVisible()
    await dialog.getByRole('button', { name: 'Next sale' }).click()
    await expect(cashier.getByRole('button', { name: '1 not sent' })).toBeVisible()
    await request(manager, `/api/pos/shifts/${eastShift}/close`, 'POST', { cashierId: managerId, pin: '8264', counted: 120, counts: [] })
    await cashier.context().setOffline(false)
    await expect(cashier.getByRole('button', { name: '1 not sent' })).toHaveCount(0, { timeout: 30_000 })
    const lateShift = await request<{ record: { values: { late: number; difference: string } } }>(manager, `/api/records/pos.shift/${eastShift}`)
    expect(lateShift.record.values.late).toBe(1)
    expect(Number(lateShift.record.values.difference)).toBe(0)

    await openTill(cashier, tillIds[1]!, cashierName)
    await cashier.getByRole('button', { name: 'More' }).click()
    await cashier.getByRole('menuitem', { name: 'Return or exchange' }).click()
    await dialog.getByLabel('Number on the receipt').fill(receiptNumber)
    await dialog.getByRole('button', { name: 'Find' }).click()
    await expect(dialog.getByText(`Sold at ${shopNames[0]} · Returning to ${shopNames[1]}`)).toBeVisible()
    await dialog.getByLabel(`Comes back: ${name}`).fill('1')
    await dialog.getByRole('button', { name: 'Put on the bill' }).click()
    await showBill(cashier)
    await bill.getByRole('button', { name: 'Give back' }).click()
    await dialog.getByLabel('Manager').selectOption({ label: managerName })
    await dialog.getByLabel('PIN', { exact: true }).fill('8264')
    await dialog.getByRole('button', { name: 'Approve' }).click()
    await dialog.getByRole('button', { name: 'Finish the return' }).click()
    await expect(dialog.getByText('10.00 given back')).toBeVisible()
    await dialog.getByRole('button', { name: 'Next sale' }).click()
    const { warehouses } = await request<{ warehouses: { id: string; level: { onHand: string } }[] }>(manager, `/api/inventory/items/${item}`)
    expect(Number(warehouses.find((spot) => spot.id === stockrooms[0])!.level.onHand)).toBe(2)
    expect(Number(warehouses.find((spot) => spot.id === stockrooms[1])!.level.onHand)).toBe(1)

    await cashier.getByRole('button', { name: 'More' }).click()
    await cashier.getByRole('menuitem', { name: 'Close the shift' }).click()
    await dialog.getByLabel('Cash in the drawer').fill('85')
    await dialog.getByLabel('PIN', { exact: true }).fill('1973')
    await dialog.getByRole('button', { name: 'Close the shift' }).click()
    await expect(cashier.getByText(/the drawer has .* less/i)).toBeVisible()

    const westShift = `${tillCodes[1]}-1`
    await manager.goto(`${base}/pos/settlement`)
    await manager.getByRole('link', { name: `${westShift} · Needs explanation` }).click()
    const explanation = 'Five short when counting the West till.'
    await manager.getByRole('textbox', { name: 'Explanation' }).fill(explanation)
    await manager.getByRole('button', { name: 'Save explanation' }).click()
    await expect(manager.getByRole('region', { name: 'Shift settlement' }).getByRole('status')).toHaveText('Awaiting review')
    await accountant.goto(`${base}/pos/settlement`)
    await accountant.getByRole('link', { name: `${westShift} · Awaiting review` }).click()
    const settlement = accountant.getByRole('region', { name: 'Shift settlement' })
    await expect(settlement.getByText(explanation)).toBeVisible()
    await settlement.getByRole('textbox', { name: 'Review note (optional)' }).fill('Compared the receipt and drawer count.')
    await settlement.getByRole('button', { name: 'Confirm review' }).click()
    await expect(settlement.getByRole('status')).toHaveText('Reviewed')
    await noSidewaysScroll(accountant)
    await accountant.goto(`${base}/pos/settlement`)
    // Only in the list: the menu also links to it, as a page that was opened last.
    const waiting = accountant.getByRole('region', { name: 'Shift settlement differences' })
    await expect(waiting).toBeVisible()
    await expect(waiting.getByRole('link', { name: new RegExp(westShift) })).toHaveCount(0)
  } finally {
    await Promise.all(colleagues.map((colleague) => colleague.context().close()))
  }
})

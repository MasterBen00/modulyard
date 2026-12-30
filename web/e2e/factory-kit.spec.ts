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

const act = (page: Page, type: string, id: string, action: string) =>
  request(page, `/api/records/${type}/${id}/actions/${action}`, 'POST', {})

test('the Factory kit recovers stock and publishes a maintenance-aware start to the floor', async ({ page, browser }, info) => {
  test.setTimeout(150_000)
  await page.goto('/')
  const origin = new URL(page.url()).origin
  const { roles } = await request<{ roles: { id: string; name: string }[] }>(page, '/api/roles')
  const staff: Page[] = []
  try {
    for (const name of ['Production manager', 'Technician', 'Store keeper', 'Operator']) {
      const role = roles.find((r) => r.name === name)
      expect(role).toBeDefined()
      const email = `${unique('factory').replace(' ', '-')}@example.test`
      await request(page, '/api/invitations', 'POST', { email, roleId: role!.id })
      const link = await emailedLink(email)
      const colleague = await browser.newPage({ ...info.project.use, storageState: { cookies: [], origins: [] } })
      staff.push(colleague)
      await colleague.goto(link)
      await request(colleague, '/api/auth/start')
      await request(colleague, '/api/auth/invitation/accept', 'POST', { token: new URL(link).hash.slice(1), name, password: 'test-factory-Example-2026!' })
      await colleague.goto(origin)
    }
    const [planner, technician, keeper, operator] = staff as [Page, Page, Page, Page]
    const today = dayAhead(0)
    const tomorrow = dayAhead(1)
    const lateArrival = dayAhead(3)
    await request(page, '/api/manufacturing/settings', 'PUT', { overhead: 0, plannedTime: true, daysOff: [] })
    const storeName = unique('Source warehouse')
    const factoryName = unique('Factory warehouse')
    const source = await create(page, 'inventory.warehouse', { name: storeName })
    const destination = await create(page, 'inventory.warehouse', { name: factoryName })
    const unit = await create(page, 'catalogue.unit', { name: unique('Part'), symbol: 'pc', decimals: 0 })
    const partName = unique('Sheet metal')
    const productName = unique('Industrial panel')
    const part = await create(page, 'catalogue.item', { name: partName, kind: 'GOODS', unitId: unit, cost: 5, state: 'ACTIVE' })
    const product = await create(page, 'catalogue.item', { name: productName, kind: 'GOODS', unitId: unit, cost: 20, state: 'ACTIVE' })
    const supplier = await create(page, 'contacts.contact', { name: unique('Supplier'), kind: 'ORGANISATION', supplier: true })
    const supplierReceipt = await create(keeper, 'inventory.receipt', { warehouseId: source, contactId: supplier, lines: [{ itemId: part, quantity: 6, cost: 5 }] })
    await act(keeper, 'inventory.receipt', supplierReceipt, 'receive')
    const centre = await create(page, 'manufacturing.work_centre', { name: unique('Press'), dayHours: 8, labourRate: 20 })
    const list = await create(planner, 'manufacturing.material_list', { itemId: product, lines: [{ itemId: part, quantity: 1 }], steps: [{ name: 'Press panel', centreId: centre, runMinutes: 30 }] })
    await act(planner, 'manufacturing.material_list', list, 'use')
    const order = await create(planner, 'manufacturing.order', { itemId: product, quantity: 4, warehouseId: destination, startsOn: today, dueOn: tomorrow })
    await act(planner, 'manufacturing.order', order, 'release')
    const maintenance = unique('Press service')
    await create(technician, 'manufacturing.maintenance_window', { name: maintenance, centreId: centre, startsOn: today, endsOn: tomorrow })

    await planner.goto(`${origin}/manufacturing/planning`)
    await planner.getByRole('combobox', { name: 'Warehouse' }).fill(factoryName)
    await planner.getByRole('option', { name: factoryName }).click()
    await planner.getByRole('button', { name: `Transfer 4 from ${storeName}` }).click()
    await planner.getByRole('dialog').getByRole('button', { name: 'Draft transfer' }).click()
    const incoming = planner.getByRole('region', { name: 'Expected stock transfers' })
    await expect(incoming).toContainText(partName)
    const transfer = await incoming.getByRole('link', { name: 'Draft stock transfer' }).getAttribute('href')
    expect(transfer).toBeTruthy()
    await noSidewaysScroll(planner)
    const transferId = transfer!.split('/').at(-1)!
    await act(keeper, 'inventory.transfer', transferId, 'send')
    await keeper.goto(`${origin}${transfer}`)
    const arrival = keeper.getByRole('region', { name: 'Transfer arrival' })
    await arrival.getByLabel('Expected arrival').fill(lateArrival)
    await arrival.getByRole('button', { name: 'Update arrival' }).click()
    // The button is also grey while it saves, so wait for the message.
    await expect(keeper.getByText('Expected arrival updated', { exact: true }).first()).toBeVisible()

    await planner.goto(`${origin}/manufacturing/schedule`)
    await expect(planner.getByRole('region', { name: 'Work centres' })).toContainText(maintenance)
    const scheduled = planner.getByRole('listitem').filter({ hasText: productName })
    await expect(scheduled).toContainText('Waits for')
    await scheduled.getByRole('button', { name: 'Use forecast start' }).click()
    await expect(scheduled).toContainText('Scheduled for')
    const { record } = await request<{ record: { values: { scheduledOn: string; dueOn: string } } }>(planner, `/api/records/manufacturing.order/${order}`)
    expect(record.values.scheduledOn).toBe(lateArrival)
    expect(record.values.dueOn).toBe(tomorrow)
    await act(keeper, 'inventory.transfer', transferId, 'arrive')
    const materials = await request<{ materials: { reserved: number; missing: number }[] }>(planner, `/api/manufacturing/orders/${order}`)
    expect(Number(materials.materials[0]!.reserved)).toBe(4)
    expect(Number(materials.materials[0]!.missing)).toBe(0)
    await operator.goto(`${origin}/manufacturing/floor`)
    await expect(operator.getByRole('link', { name: new RegExp(productName) })).toContainText('Scheduled for')
    await noSidewaysScroll(operator)
  } finally {
    await Promise.all(staff.map((person) => person.context().close()))
  }
})

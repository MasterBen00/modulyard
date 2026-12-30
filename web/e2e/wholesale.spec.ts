import { expect, test, type Page } from '@playwright/test'
import { change, create, dayAhead, emailedLink, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

async function request<T>(page: Page, path: string, method = 'GET', body?: object): Promise<T> {
  return page.evaluate(async ({ path, method, body }) => {
    const token = decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '')
    const response = await fetch(path, { method, headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': token }, body: body && JSON.stringify(body) })
    if (!response.ok) throw new Error(`${method} ${path}: ${response.status} ${await response.text()}`)
    const text = await response.text()
    return text ? JSON.parse(text) : null
  }, { path, method, body })
}

const sale = 'sales.order', purchase = 'purchasing.order', delivery = 'inventory.delivery', receipt = 'inventory.receipt', invoice = 'accounting.invoice', bill = 'accounting.bill'
const act = (page: Page, type: string, id: string, action: string) => request(page, `/api/records/${type}/${id}/actions/${action}`, 'POST', {})
const documents = (page: Page, type: string, id: string) => request<{ type: string; id: string; number: string; title: string }[]>(page, `/api/accounting/order-documents/${type}/${id}`)
const draft = async (page: Page, type: string, id: string, wanted: string) => {
  const matching = (await documents(page, type, id)).filter(doc => doc.type === wanted && doc.number === 'Draft')
  expect(matching).toHaveLength(1)
  return matching[0]!.id
}

test('Wholesale from purchasing through a split sale, payment and return', async ({ page, browser }) => {
  test.setTimeout(120_000)
  await page.goto('/')
  const roles = (await request<{ roles: { id: string; name: string }[] }>(page, '/api/roles')).roles
  const expectedRoles = ['Seller', 'Store keeper', 'Accountant']
  expect(roles.map(role => role.name)).toEqual(expect.arrayContaining(expectedRoles))
  const colleagues: Page[] = []
  try {
    for (const name of expectedRoles) {
      const roleId = roles.find(role => role.name === name)!.id
      const email = `${unique('wholesale').replace(' ', '-') }@example.test`
      await request(page, '/api/invitations', 'POST', { email, roleId })
      const link = await emailedLink(email)
      const colleague = await browser.newPage({ storageState: { cookies: [], origins: [] } })
      colleagues.push(colleague)
      await colleague.goto(link)
      await request(colleague, '/api/auth/start')
      await request(colleague, '/api/auth/invitation/accept', 'POST', {
        token: new URL(link).hash.slice(1), name: `Wholesale ${name}`, password: 'test-wholesale-Example-2026!',
      })
    }
    const [seller, store, accountant] = colleagues as [Page, Page, Page]
    const branch = await create(page, 'organisation.branch', { name: unique('Warehouse branch') })
    const first = await create(page, 'inventory.warehouse', { name: unique('Main wholesale store'), branchId: branch })
    const second = await create(page, 'inventory.warehouse', { name: unique('Second wholesale store') })
    const supplier = await create(page, 'contacts.contact', { name: unique('Supplier'), kind: 'ORGANISATION', supplier: true })
    const customer = await create(page, 'contacts.contact', { name: unique('Wholesale customer'), kind: 'ORGANISATION', customer: true })
    const unit = await create(page, 'catalogue.unit', { name: unique('Unit'), symbol: 'pc', decimals: 0 })
    const item = await create(page, 'catalogue.item', { name: unique('Wholesale case'), kind: 'GOODS', state: 'ACTIVE', unitId: unit, salesPrice: 10, cost: 4 })
    const tillAccounts = await request<{ rows: { id: string }[] }>(accountant, '/api/records/accounting.account/find', 'POST', { filters: [{ field: 'code', operator: 'is', value: '1010' }] })
    const bank = tillAccounts.rows[0]!.id

    for (const [warehouseId, quantity] of [[first, 60], [second, 40]]) {
      const order = await create(page, purchase, { contactId: supplier, warehouseId, lines: [{ itemId: item, quantity, price: 4 }] })
      await act(page, purchase, order, 'place')
      await act(store, receipt, await draft(page, purchase, order, receipt), 'receive')
      await act(accountant, purchase, order, 'bill')
      const supplierBill = await draft(accountant, purchase, order, bill)
      await change(accountant, bill, supplierBill, { reference: unique('Supplier invoice') })
      await act(accountant, bill, supplierBill, 'post')
    }

    const ageing = () => request<{ result: { rows: { values: (string | number | null)[] }[] } }>(accountant, `/api/reports/accounting.trial_balance?on=${dayAhead(0)}`)
    const balance = (report: Awaited<ReturnType<typeof ageing>>, code: string) => {
      const row = report.result.rows.find(row => String(row.values[0]).startsWith(`${code} `))
      return Number(row?.values[1] ?? 0) - Number(row?.values[2] ?? 0)
    }
    const opening = await ageing()
    const order = await create(seller, sale, { contactId: customer, warehouseId: first, lines: [{ itemId: item, quantity: 100, price: 10 }] })
    await act(seller, sale, order, 'confirm')
    const firstShipment = await draft(accountant, sale, order, delivery)
    const picked = async (shipment: string, amount: number) => {
      const { record } = await request<{ record: { values: { lines: object[] } } }>(store, `/api/records/${delivery}/${shipment}`)
      await change(store, delivery, shipment, { lines: record.values.lines.map(line => ({ ...line, picked: amount })) })
    }
    await picked(firstShipment, 60)
    await act(store, delivery, firstShipment, 'deliver')
    await act(accountant, sale, order, 'bill')
    const firstInvoice = await draft(accountant, sale, order, invoice)
    await act(accountant, invoice, firstInvoice, 'post')
    const secondShipment = await draft(accountant, sale, order, delivery)
    const { record: backorder } = await request<{ record: { version: number } }>(store, `/api/records/${delivery}/${secondShipment}`)
    await request(store, `/api/inventory/deliveries/${secondShipment}/warehouse`, 'PUT', { warehouse: second, version: backorder.version })
    await act(store, delivery, secondShipment, 'deliver')
    await act(accountant, sale, order, 'bill')
    await act(accountant, invoice, await draft(accountant, sale, order, invoice), 'post')
    const payment = await create(accountant, 'accounting.receipt', { contactId: customer, accountId: bank, amount: 200, lines: [{ documentId: firstInvoice, amount: 200 }] })
    await act(accountant, 'accounting.receipt', payment, 'post')

    await act(seller, sale, order, 'return')
    const groups = await request<{ rows: { id: string; values: { orderId: string } }[] }>(store, '/api/records/sales.return/find', 'POST', { filters: [{ field: 'orderId', operator: 'is', value: order }] })
    expect(groups.rows).toHaveLength(1)
    const back = groups.rows[0]!.id
    const original = await request<{ record: { values: { lines: object[] } } }>(store, `/api/records/sales.return/${back}`)
    await change(store, 'sales.return', back, { lines: original.record.values.lines.map(line => ({ ...line, quantity: 10, condition: 'GOOD' })) })
    await act(store, 'sales.return', back, 'finish')

    const { level } = await request<{ level: { onHand: string; reserved: string } }>(store, `/api/inventory/items/${item}`)
    expect([Number(level.onHand), Number(level.reserved)]).toEqual([10, 0])
    const billing = await request<{ documents: { kind: string; balance: string; amount: string }[] }[]>(accountant, `/api/sales/orders/${order}/billing`)
    expect(billing.flatMap(group => group.documents).map(doc => [doc.kind, Number(doc.amount)]).sort()).toEqual([['CREDIT', 100], ['NORMAL', 400], ['NORMAL', 600]])
    expect(billing.flatMap(group => group.documents).filter(doc => doc.kind === 'NORMAL').reduce((sum, doc) => sum + Number(doc.balance), 0)).toBe(700)
    const closing = await ageing()
    expect(balance(closing, '1100') - balance(opening, '1100')).toBe(700)
    await accountant.goto(`/r/sales.order/${order}`)
    await expect(accountant.getByRole('region', { name: 'Order billing' }).getByRole('link', { name: /Credit note/ })).toBeVisible()
    await noSidewaysScroll(accountant)
    expect(await request(seller, `/api/sales/orders/${order}/billing`)).toEqual([])
  } finally {
    await Promise.all(colleagues.map(colleague => colleague.context().close()))
  }
})

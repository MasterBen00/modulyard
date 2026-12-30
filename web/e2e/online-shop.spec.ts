import { expect, test, type Page } from '@playwright/test'
import { change, create, emailedLink, noSidewaysScroll, SIGNED_IN, unique } from './help'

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

const act = (page: Page, type: string, id: string, action: string) => request(page, `/api/records/${type}/${id}/actions/${action}`, 'POST', {})
const values = async <T,>(page: Page, type: string, id: string) =>
  (await request<{ record: { values: T } }>(page, `/api/records/${type}/${id}`)).record.values
const find = (page: Page, type: string, field: string, value: string) => request<{ rows: { id: string }[] }>(
  page, `/api/records/${type}/find`, 'POST', { filters: [{ field, operator: 'is', value }] })

test('a business purchase is approved, shipped, returned and reconciled', async ({ page, browser }, info) => {
  test.setTimeout(150_000)
  await page.goto('/')
  const origin = new URL(page.url()).origin
  const { roles } = await request<{ roles: { id: string; name: string }[] }>(page, '/api/roles')
  const visitors: Page[] = []
  const outside = async () => {
    const visitor = await browser.newPage({ ...info.project.use, storageState: { cookies: [], origins: [] } })
    visitors.push(visitor)
    return visitor
  }
  try {
    const staff: Page[] = []
    for (const name of ['Shop manager', 'Order desk', 'Accountant']) {
      const role = roles.find((r) => r.name === name)
      expect(role).toBeDefined()
      const email = `${unique('online').replace(' ', '-')}@example.test`
      await request(page, '/api/invitations', 'POST', { email, roleId: role!.id })
      const link = await emailedLink(email)
      const colleague = await outside()
      staff.push(colleague)
      await colleague.goto(link)
      await request(colleague, '/api/auth/start')
      await request(colleague, '/api/auth/invitation/accept', 'POST', { token: new URL(link).hash.slice(1), name, password: 'test-online-shop-Example-2026!' })
      await colleague.goto(origin)
    }
    const [manager, desk, accountant] = staff as [Page, Page, Page]
    const warehouse = await create(page, 'inventory.warehouse', { name: unique('Online dispatch') })
    const unit = await create(page, 'catalogue.unit', { name: unique('Piece'), symbol: 'pc', decimals: 0 })
    const itemName = unique('Online mug')
    const item = await create(page, 'catalogue.item', { name: itemName, kind: 'GOODS', state: 'ACTIVE', unitId: unit, cost: 12, salesPrice: 30 })
    const supplier = await create(page, 'contacts.contact', { name: unique('Online supplier'), kind: 'ORGANISATION', supplier: true })
    const incoming = await create(page, 'inventory.receipt', { contactId: supplier, warehouseId: warehouse, lines: [{ itemId: item, quantity: 5, cost: 12 }] })
    await act(page, 'inventory.receipt', incoming, 'receive')
    await create(manager, 'website.product', { itemId: item, online: true })
    const settings = await request<{ site: Record<string, unknown>; url: string }>(manager, '/api/website/settings')
    const base = new URL(settings.url, origin).href.replace(/\/$/, '')
    await request(manager, '/api/website/settings', 'PUT', { ...settings.site, warehouse, trade: 'ALSO', payBank: true, returnDays: 14 })
    const bank = String(settings.site.account)

    const emails = Array.from({ length: 2 }, () => `${unique('business').replace(' ', '-')}@example.test`)
    const businessName = unique('Cafe')
    const business = await create(page, 'contacts.contact', { name: businessName, kind: 'ORGANISATION', customer: true })
    for (const [i, email] of emails.entries()) {
      const member = await create(manager, 'website.buyer', { name: i ? 'Approver' : 'Buyer', business: businessName, email, contactId: business, purchaseApproval: i === 0, approvesPurchases: i === 1 })
      await act(manager, 'website.buyer', member, 'approve')
    }
    const buyer = await outside()
    const approver = await outside()
    for (const [i, visitor] of [buyer, approver].entries()) {
      await visitor.goto(`${base}/account`)
      await visitor.getByLabel('Email').fill(emails[i]!)
      await visitor.getByRole('button', { name: 'Send me a link' }).click()
      await expect(visitor.getByText(/check your email|sent a link/i)).toBeVisible()
      let signInLink = ''
      await expect.poll(async () => (signInLink = await emailedLink(emails[i]!)), { timeout: 20_000 }).toContain('/account/enter?token=')
      await visitor.goto(signInLink)
      await visitor.getByRole('button', { name: 'Sign in' }).click()
      await expect(visitor.getByRole('link', { name: 'Purchase requests' })).toBeVisible()
    }

    const form = (path: string, fields: Record<string, string>) => buyer.request.post(base + path, { form: fields, maxRedirects: 0 })
    expect((await form('/basket', { item, quantity: '2' })).status()).toBe(303)
    await buyer.goto(`${base}/basket`)
    await buyer.getByLabel('List name').fill('Cafe supplies')
    await buyer.getByRole('button', { name: 'Save basket as a list' }).click()
    await expect(buyer.getByRole('heading', { name: 'Cafe supplies' })).toBeVisible()
    const reference = unique('PO')
    const address = await form('/checkout', { kind: 'DELIVER', name: 'Buyer', email: emails[0]!, line1: '12 Test Road', city: 'Dhaka', reference })
    expect(address.status()).toBe(303)
    await buyer.goto(new URL(address.headers().location!, origin).href)
    if (buyer.url().endsWith('/checkout/delivery')) {
      await buyer.locator('input[name=way]').first().check()
      await buyer.getByRole('button', { name: 'Go on' }).click()
    }
    const submit = async () => {
      await buyer.locator('input[name=pay][value=BANK]').check()
      const terms = buyer.locator('input[name=terms]')
      if (await terms.count()) await terms.check()
      await buyer.getByRole('button', { name: 'Order now' }).click()
    }
    await submit()
    await expect(buyer.getByText('Awaiting approval', { exact: false })).toBeVisible()
    const storeOrder = 'website.store_order'
    expect((await find(desk, storeOrder, 'reference', reference)).rows).toHaveLength(0)
    await approver.getByRole('link', { name: 'Purchase requests' }).click()
    await expect(approver.getByRole('heading', { name: reference })).toBeVisible()
    await approver.getByRole('button', { name: 'Approve', exact: true }).click()
    await buyer.reload()
    await buyer.getByRole('link', { name: 'Continue to checkout' }).click()
    await submit()
    await expect(buyer.getByText(reference, { exact: true })).toBeVisible()
    const onlineId = (await find(desk, storeOrder, 'reference', reference)).rows[0]!.id
    const order = await values<{ orderId: string; total: string }>(desk, storeOrder, onlineId)
    await act(manager, storeOrder, onlineId, 'paid')

    const docs = () => request<{ type: string; id: string; title: string }[]>(accountant, `/api/accounting/order-documents/sales.order/${order.orderId}`)
    const delivery = (await docs()).find((d) => d.type === 'inventory.delivery')
    expect(delivery).toBeDefined()
    await act(desk, 'inventory.delivery', delivery!.id, 'deliver')
    await expect.poll(async () => (await values<{ state: string }>(desk, storeOrder, onlineId)).state).toBe('SENT')
    await buyer.reload()
    await expect(buyer.getByText(/^Sent on /)).toBeVisible()
    const billing = () => request<{ documents: { kind: string; balance: string; amount: string }[] }[]>(accountant, `/api/sales/orders/${order.orderId}/billing`)
    await expect.poll(async () => (await billing()).flatMap((group) => group.documents).map((doc) => [doc.kind, Number(doc.balance)]), { timeout: 30_000 }).toEqual([['NORMAL', 0]])
    await buyer.getByText('Send something back', { exact: true }).click()
    await buyer.getByRole('spinbutton', { name: `${itemName}, at most 2` }).fill('1')
    await buyer.getByRole('button', { name: 'Ask to send back' }).click()
    await expect(buyer.getByText(/we know that you want to send something back/i)).toBeVisible()
    const saleReturn = 'sales.return'
    const returnId = (await find(desk, saleReturn, 'orderId', order.orderId)).rows[0]!.id
    const { lines } = await values<{ lines: object[] }>(manager, saleReturn, returnId)
    await change(manager, saleReturn, returnId, { outcome: 'REFUND', accountId: bank, lines: lines.map((line) => ({ ...line, quantity: 1, condition: 'GOOD' })) })
    await act(manager, saleReturn, returnId, 'finish')
    expect(Number((await values<{ refunded: string }>(accountant, saleReturn, returnId)).refunded)).toBe(30)
    expect((await billing()).flatMap((group) => group.documents).map((doc) => [doc.kind, Number(doc.balance)]).sort()).toEqual([['CREDIT', 0], ['NORMAL', 0]])
    const stock = await request<{ level: { onHand: string } }>(accountant, `/api/inventory/items/${item}`)
    expect(Number(stock.level.onHand)).toBe(4)
    await accountant.goto(`${origin}/subscriptions/billing`)
    await expect(accountant.getByRole('heading', { name: 'Billing exceptions' })).toBeVisible()
    await expect(accountant.getByRole('region', { name: 'Overdue invoices' })).toBeVisible()
    await noSidewaysScroll(accountant)
  } finally {
    await Promise.all(visitors.map((visitor) => visitor.context().close()))
  }
})

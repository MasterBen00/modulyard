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

const act = (page: Page, type: string, id: string, action: string) => request(page, `/api/records/${type}/${id}/actions/${action}`, 'POST', {})
const values = async <T,>(page: Page, type: string, id: string) =>
  (await request<{ record: { values: T } }>(page, `/api/records/${type}/${id}`)).record.values

test('the Agency kit carries a customer commitment into paid project work and handles a warranty repair', async ({ page, browser }, info) => {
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
    for (const name of ['Account manager', 'Project manager', 'Support agent', 'Accountant']) {
      const role = roles.find((r) => r.name === name)
      expect(role).toBeDefined()
      const email = `${unique('agency').replace(' ', '-')}@example.test`
      await request(page, '/api/invitations', 'POST', { email, roleId: role!.id })
      const link = await emailedLink(email)
      const colleague = await outside()
      staff.push(colleague)
      await colleague.goto(link)
      await request(colleague, '/api/auth/start')
      await request(colleague, '/api/auth/invitation/accept', 'POST', { token: new URL(link).hash.slice(1), name, password: 'test-agency-Example-2026!' })
      await colleague.goto(origin)
    }
    const [account, projectManager, support, accountant] = staff as [Page, Page, Page, Page]
    const client = await create(page, 'contacts.contact', { name: unique('Design client'), kind: 'ORGANISATION', customer: true })
    const dealName = unique('Site refresh')
    const deal = await create(account, 'crm.deal', { name: dealName, contactId: client, note: 'Internal cost estimate' })
    await account.goto(`${origin}/r/crm.deal/${deal}`)
    const plan = account.getByRole('region', { name: 'Mutual action plan' })
    const promise = 'Approve the responsive layout'
    await plan.getByRole('textbox', { name: 'Commitment' }).fill(promise)
    await plan.getByLabel('Due date').fill(dayAhead(7))
    await plan.getByLabel('Responsible side').selectOption('CUSTOMER')
    await plan.getByRole('button', { name: 'Add commitment' }).click()
    await expect(plan.getByText(promise)).toBeVisible()
    await plan.getByRole('button', { name: 'Create customer link' }).click()
    const link = plan.getByRole('textbox', { name: 'Customer link' })
    await expect(link).toHaveValue(/\/open\/crm\/deal-plan\//)
    const customer = await outside()
    await customer.goto(await link.inputValue())
    await expect(customer.getByRole('heading', { name: dealName })).toBeVisible()
    await expect(customer.getByText('Internal cost estimate')).toHaveCount(0)
    await customer.getByLabel(`Your name for ${promise}`).fill('Alex Client')
    await customer.getByRole('button', { name: 'Acknowledge' }).click()
    await expect(customer.getByText('Acknowledged by Alex Client')).toBeVisible()
    await noSidewaysScroll(customer)
    const share = await request<{ commitments: { id: string; acknowledgedBy: string }[] }>(account, `/api/m/crm/deals/${deal}/plan`)
    expect(share.commitments[0]!.acknowledgedBy).toBe('Alex Client')

    const projectType = 'projects.project', changeType = 'projects.change_order'
    const project = await create(projectManager, projectType, { name: dealName, contactId: client, billing: 'FIXED', price: 1000, budget: 600, budgetHours: 20 })
    const evidence = `Alex Client · Deal ${deal} · Commitment ${share.commitments[0]!.id}`
    const change = await create(projectManager, changeType, { name: 'Responsive layout', projectId: project, scope: promise,
      priceDelta: 200, budgetDelta: 100, hoursDelta: 4, evidence })
    await act(projectManager, changeType, change, 'submit')
    await accountant.goto(`${origin}/r/${changeType}/${change}`)
    await expect(accountant.getByText(evidence, { exact: true })).toBeVisible()
    await act(accountant, changeType, change, 'approve')
    const adjusted = await values<{ price: string; budget: string; budgetHours: string }>(projectManager, projectType, project)
    expect([Number(adjusted.price), Number(adjusted.budget), Number(adjusted.budgetHours)]).toEqual([1200, 700, 24])
    const { id: invoice } = await request<{ id: string }>(accountant, `/api/projects/${project}/bill`, 'POST', {})
    await act(accountant, 'accounting.invoice', invoice, 'post')
    const cash = await request<{ rows: { id: string }[] }>(accountant, '/api/records/accounting.account/find', 'POST', { filters: [{ field: 'kind', operator: 'is', value: 'BANK' }] })
    const total = Number((await values<{ total: string }>(accountant, 'accounting.invoice', invoice)).total)
    const receipt = await create(accountant, 'accounting.receipt', { contactId: client, amount: total, accountId: cash.rows[0]!.id, lines: [{ documentId: invoice, amount: total }] })
    await act(accountant, 'accounting.receipt', receipt, 'post')
    expect((await values<{ state: string }>(accountant, 'accounting.invoice', invoice)).state).toBe('PAID')

    const warehouse = await create(page, 'inventory.warehouse', { name: unique('Agency parts') })
    const unit = await create(page, 'catalogue.unit', { name: unique('Piece'), symbol: 'pc', decimals: 0 })
    const part = await create(page, 'catalogue.item', { name: unique('Switch'), kind: 'GOODS', state: 'ACTIVE', unitId: unit, cost: 8 })
    const supplier = await create(page, 'contacts.contact', { name: unique('Repair supplier'), kind: 'ORGANISATION', supplier: true })
    const stock = await create(page, 'inventory.receipt', { contactId: supplier, warehouseId: warehouse, lines: [{ itemId: part, quantity: 3, cost: 8 }] })
    await act(page, 'inventory.receipt', stock, 'receive')
    const repair = await create(support, 'helpdesk.repair', { product: 'Control panel', contactId: client, problem: 'Broken switch',
      decision: 'YES', decisionReason: 'Client warranty', warehouseId: warehouse, lines: [{ kind: 'PART', text: 'Switch', itemId: part, quantity: 1, price: 25 },
        { kind: 'WORK', text: 'Travel', quantity: 1, price: 30, neverFree: true }] })
    await act(support, 'helpdesk.repair', repair, 'agree')
    await act(support, 'helpdesk.repair', repair, 'ready')
    await act(support, 'helpdesk.repair', repair, 'issue')
    await act(accountant, 'helpdesk.repair', repair, 'bill')
    const resolved = await values<{ warranty: string; invoiceId: string; deliveryId: string }>(accountant, 'helpdesk.repair', repair)
    expect(resolved.warranty).toBe('YES')
    expect(resolved.deliveryId).toBeTruthy()
    const repairInvoice = await values<{ total: string; lines: { description: string }[] }>(accountant, 'accounting.invoice', resolved.invoiceId)
    expect(Number(repairInvoice.total)).toBe(30)
    expect(repairInvoice.lines.map((line) => line.description)).toEqual(['Travel'])
  } finally {
    await Promise.all(visitors.map((visitor) => visitor.context().close()))
  }
})

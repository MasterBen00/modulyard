import { expect, test, type Page } from '@playwright/test'
import { change, companyTimeZone, create, dayAhead, inviteIntoKit, kitRequest, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN, actionTimeout: 12_000 })

const action = (page: Page, type: string, id: string, key: string) =>
  kitRequest(page, `/api/records/${type}/${id}/actions/${key}`, 'POST', {})

test('Property staff reconcile a building and independently approve the owner payout', async ({ page, browser }, info) => {
  test.setTimeout(150_000)
  await page.goto('/')
  const origin = new URL(page.url()).origin
  const staff: Page[] = []
  try {
    for (const role of ['Property manager', 'Accountant', 'Guard']) staff.push(await inviteIntoKit(page, browser, info.project.use, role))
    const [manager, finance, guard] = staff as [Page, Page, Page]
    const current = new Date(`${dayAhead(0, await companyTimeZone(page)).slice(0, 7)}-01T00:00:00Z`)
    const end = new Date(current.getTime() - 86_400_000).toISOString().slice(0, 10)
    const month = `${end.slice(0, 7)}-01`
    const mid = `${end.slice(0, 7)}-15`
    const house = await create(page, 'property.property', { name: unique('Property'), kind: 'HOMES' })
    const block = await create(page, 'property.building', { name: unique('Building'), propertyId: house })
    const ownerName = unique('Landlord')
    const owner = await create(manager, 'contacts.contact', { name: ownerName, kind: 'PERSON', customer: true })
    const tenant = await create(manager, 'contacts.contact', { name: unique('Tenant'), kind: 'PERSON', customer: true })
    const unit = await create(manager, 'property.unit', { name: unique('Flat'), propertyId: house, buildingId: block, kind: 'HOME', size: 50, owners: [{ contactId: owner, share: 100 }] })
    const lease = await create(manager, 'property.lease', { unitId: unit, contactId: tenant, startsOn: month, endsOn: end, rent: 1000, deposit: 300, firstOfMonth: true, paysShared: true })
    await action(manager, 'property.lease', lease, 'start')
    const rule = await create(page, 'property.rule', { name: unique('By size'), by: 'SIZE', emptyPays: true })
    const costName = unique('Lift service')
    const cost = await create(manager, 'property.cost', { name: costName, propertyId: house, fromDate: month, toDate: end, amount: 100, ruleId: rule, receipt: 'LIFT-1' })
    await action(manager, 'property.cost', cost, 'approve')
    await action(finance, 'property.cost', cost, 'share')
    const { first: invoice } = await kitRequest<{ first: string }>(finance, '/api/property/bills', 'POST', { post: false, picks: [{ contact: tenant, lease, unit }] })
    await change(finance, 'accounting.invoice', invoice, { date: mid, dueOn: mid })
    await action(finance, 'accounting.invoice', invoice, 'post')
    const { rows } = await kitRequest<{ rows: { id: string }[] }>(finance, '/api/records/accounting.account/find', 'POST', { filters: [{ field: 'code', operator: 'is', value: '1000' }] })
    const accountId = rows[0]!.id
    await kitRequest(finance, '/api/property/payments', 'POST', { contactId: tenant, leaseId: lease, amount: 440, accountId, date: mid })
    await kitRequest(page, `/api/property/leases/${lease}/deposit/receive`, 'POST', { amount: 300, accountId, date: mid })

    const building = `${origin}/r/property.building/${block}`
    await kitRequest(guard, `/api/property/buildings/${block}/close`, 'GET', undefined, 403)
    await manager.goto(building)
    const preparation = manager.getByRole('region', { name: 'Building close' })
    await expect(preparation).toContainText('600.00')
    await expect(preparation).toContainText('300.00')
    await preparation.getByText('Shared cost breakdown').click()
    await expect(preparation.getByRole('link', { name: costName })).toHaveAttribute('href', `/r/property.cost/${cost}`)
    await preparation.getByLabel('Management fee (%)').fill('10')
    await preparation.getByRole('button', { name: 'Prepare close' }).click()
    await expect(preparation).toContainText('Prepared by Property manager')
    await expect(preparation).toContainText('360.00')
    await expect(preparation.getByRole('button', { name: 'Approve close and payouts' })).toHaveCount(0)
    await noSidewaysScroll(manager)

    await finance.goto(building)
    const approval = finance.getByRole('region', { name: 'Building close' })
    await expect(approval).toContainText(ownerName)
    await approval.getByRole('button', { name: 'Approve close and payouts' }).click()
    await expect(approval).toContainText('Approved by Accountant')
    await expect(approval).toContainText('360.00')
    await approval.getByText('Rent invoices').click()
    await expect(approval.locator(`a[href="/r/accounting.invoice/${invoice}"]`)).toBeVisible()
    await noSidewaysScroll(finance)
  } finally {
    await Promise.all(staff.map((person) => person.context().close()))
  }
})

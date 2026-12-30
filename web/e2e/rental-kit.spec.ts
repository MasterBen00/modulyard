import { expect, test, type Page } from '@playwright/test'
import { change, companyTimeZone, create, dayAhead, emailedLink, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN, actionTimeout: 12_000 })

const proof = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg=='

async function call<T>(page: Page, path: string, method = 'GET', body?: object, status?: number): Promise<T> {
  return page.evaluate(async ({ path, method, body, status }) => {
    const token = decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '')
    const response = await fetch(path, { method, headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': token }, body: body && JSON.stringify(body) })
    const text = await response.text()
    if (status === undefined ? !response.ok : response.status !== status) throw new Error(`${method} ${path}: ${response.status} ${text}`)
    return text ? JSON.parse(text) : null
  }, { path, method, body, status })
}

test('Rental staff recover a branch shortage, document damage and invoice once', async ({ page, browser }, info) => {
  test.setTimeout(150_000)
  await page.goto('/')
  const origin = new URL(page.url()).origin
  const { roles } = await call<{ roles: { name: string; id: string }[] }>(page, '/api/roles')
  const staff: Page[] = []
  try {
    for (const name of ['Rental manager', 'Workshop', 'Counter', 'Accountant']) {
      const role = roles.find((r) => r.name === name)
      expect(role).toBeDefined()
      const email = `${unique('rental').replace(' ', '-')}@example.test`
      await call(page, '/api/invitations', 'POST', { email, roleId: role!.id })
      const link = await emailedLink(email)
      const colleague = await browser.newPage({ ...info.project.use, storageState: { cookies: [], origins: [] } })
      staff.push(colleague)
      await colleague.goto(link)
      await call(colleague, '/api/auth/start')
      await call(colleague, '/api/auth/invitation/accept', 'POST', { token: new URL(link).hash.slice(1), name, password: 'test-rental-Example-2026!' })
      await colleague.goto(origin)
    }
    const [manager, workshop, counter, accountant] = staff as [Page, Page, Page, Page]
    const source = await create(page, 'organisation.branch', { name: unique('Depot') })
    const pickup = await create(page, 'organisation.branch', { name: unique('Pickup') })
    const rate = await create(manager, 'rental.rate', { name: unique('Daily'), prices: [{ per: 'DAY', price: 100 }] })
    const item = await create(manager, 'rental.item', { name: unique('Camera'), kind: 'UNIT', rateId: rate, photos: true })
    const unitName = unique('Depot camera')
    const unit = await create(manager, 'rental.unit', { name: unitName, itemId: item, branchId: source })
    await create(manager, 'rental.route', { fromId: source, toId: pickup, price: 90, transferCost: 20 })
    const name = unique('Renter')
    const customer = await create(counter, 'contacts.contact', { name, kind: 'PERSON', customer: true })
    const zone = await companyTimeZone(counter)
    const contract = await create(counter, 'rental.contract', { contactId: customer, branchId: pickup, startDate: dayAhead(1, zone), endDate: dayAhead(2, zone), lines: [{ itemId: item, quantity: 1 }] })
    const contractPage = `${origin}/r/rental.contract/${contract}`
    const contractApi = `/api/rental/contracts/${contract}`
    await counter.goto(contractPage)
    await expect(counter.getByRole('region', { name: 'At the counter' })).toBeVisible()
    await expect(counter.getByRole('button', { name: 'Compare recovery options' })).toHaveCount(0)
    await call(counter, `${contractApi}/recovery`, 'GET', undefined, 403)
    await manager.goto(contractPage)
    const recovery = manager.getByRole('region', { name: 'Shortage recovery' })
    await recovery.getByRole('button', { name: 'Compare recovery options' }).click()
    await expect(recovery).toContainText(`Branch transfer · ${unitName}`)
    await expect(recovery).toContainText('20.00')
    await noSidewaysScroll(manager)
    await recovery.getByRole('button', { name: 'Reserve and plan transfer' }).click()
    const link = recovery.getByRole('link', { name: 'Transfer awaiting arrival' })
    await expect(link).toBeVisible()
    const blockId = await link.getAttribute('href')

    const out = { key: crypto.randomUUID(), person: name, signature: proof, photos: [{ content: proof }] }
    await call(counter, `${contractApi}/out`, 'POST', out, 409)
    await workshop.goto(`${origin}${blockId}`)
    await workshop.getByRole('button', { name: 'Confirm branch arrival' }).click()
    await workshop.getByRole('dialog').getByRole('button', { name: 'Confirm branch arrival' }).click()
    await expect(workshop.getByRole('dialog')).toBeHidden()
    await expect.poll(async () => {
      const equipment = await call<{ record: { values: { branchId: string } } }>(workshop, `/api/records/rental.unit/${unit}`)
      return equipment.record.values.branchId
    }).toBe(pickup)
    await call(counter, `${contractApi}/out`, 'POST', out)
    await counter.reload()
    const atCounter = counter.getByRole('region', { name: 'At the counter' })
    await expect(atCounter.getByRole('img', { name: 'Signature' })).toBeVisible()
    const view = await call<{ lines: { id: string }[] }>(counter, contractApi)
    const returning = { key: crypto.randomUUID(), person: name, branch: pickup, photos: [{ content: proof }],
      pieces: [{ hire: view.lines[0]!.id, damaged: 1, missing: 0, note: 'Cracked screen' }] }
    await call(counter, `${contractApi}/back`, 'POST', returning)
    await call(counter, `${contractApi}/back`, 'POST', returning)
    await counter.reload()
    const damage = atCounter.getByRole('link', { name: /^Damage: / })
    await expect(damage).toHaveCount(1)
    const damagePath = (await damage.getAttribute('href'))!
    const damageId = damagePath.split('/').at(-1)!
    await manager.goto(`${origin}${damagePath}`)
    await change(manager, 'rental.damage', damageId, { amount: 75 })
    await call(manager, `/api/rental/damages/${damageId}/pictures`, 'POST', { content: proof })
    await call(manager, `/api/records/rental.damage/${damageId}/actions/charge`, 'POST', {})
    const equipment = await call<{ record: { values: { state: string } } }>(workshop, `/api/records/rental.unit/${unit}`)
    expect(equipment.record.values.state).toBe('REPAIR')

    await accountant.goto(contractPage)
    const money = accountant.getByRole('region', { name: 'Money' })
    await expect(money).toContainText('75.00')
    await expect(accountant.getByRole('button', { name: 'Take back' })).toHaveCount(0)
    await noSidewaysScroll(accountant)
    await money.getByRole('button', { name: 'Make invoice' }).click()
    await expect(accountant).toHaveURL(/\/r\/accounting\.invoice\//)
    await expect(accountant.getByRole('main')).toContainText('75.00')
    await call(accountant, `${contractApi}/invoice`, 'POST', {}, 409)
  } finally {
    await Promise.all(staff.map((person) => person.context().close()))
  }
})

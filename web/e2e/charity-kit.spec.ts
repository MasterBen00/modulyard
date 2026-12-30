import { expect, test, type Page } from '@playwright/test'
import { create, inviteIntoKit, kitRequest, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN, actionTimeout: 12_000 })

const values = async (page: Page, type: string, id: string) => (await kitRequest<{ record: { values: Record<string, unknown> } }>(page, `/api/records/${type}/${id}`)).record.values
const act = (page: Page, type: string, id: string, action: string) => kitRequest(page, `/api/records/${type}/${id}/actions/${action}`, 'POST')
const hour = (from: number) => new Date(Date.now() + from * 3_600_000).toISOString()
const mail = (name: string) => `${unique(name).replace(' ', '-').toLowerCase()}@example.test`

test('From an appeal to the books, the help and the people who help', async ({ page, browser }, info) => {
  test.setTimeout(240_000)
  await page.goto('/')
  const origin = new URL(page.url()).origin
  const manager = await inviteIntoKit(page, browser, info.project.use, 'Charity manager')
  const office = await inviteIntoKit(page, browser, info.project.use, 'Gifts office')
  const worker = await inviteIntoKit(page, browser, info.project.use, 'Help worker')
  const coordinator = await inviteIntoKit(page, browser, info.project.use, 'Volunteer coordinator')
  const accountant = await inviteIntoKit(page, browser, info.project.use, 'Accountant')
  const guest = await browser.newPage({ ...info.project.use, storageState: { cookies: [], origins: [] } })
  try {
    // The owner opens the pages.
    await page.goto('/charity/settings')
    await page.getByLabel(/^Show it/).check()
    await page.getByLabel('How to give by bank').fill('Example Bank, account 12 34')
    await page.getByLabel(/^Volunteers can sign up/).check()
    await page.getByLabel(/^People can ask for help/).check()
    await page.getByRole('button', { name: 'Save' }).click()
    await expect(page.getByRole('link', { name: 'Open it' })).toHaveCount(3)
    const { give, shifts, help } = await kitRequest<{ give: string; shifts: string; help: string }>(page, '/api/charity/settings')

    // The manager starts an appeal with its own fund.
    const fund = await create(manager, 'charity.fund', { name: unique('Kitchen'), restricted: true, opening: 0 })
    const name = unique('A new kitchen')
    const appeal = await create(manager, 'charity.appeal', { name, short: 'Warm meals', about: 'Our stove is old.', goal: 1000, fundId: fund, listed: true, names: true, amounts: [{ amount: 15, text: 'Ten meals' }, { amount: 40, text: 'A big pot' }] })
    await act(manager, 'charity.appeal', appeal, 'open')

    // Somebody gives on its page, and pays with their bank.
    await guest.goto(origin + new URL(give).pathname)
    await noSidewaysScroll(guest)
    await guest.getByRole('link', { name }).click()
    await expect(guest.getByRole('heading', { name, level: 1 })).toBeVisible()
    const form = guest.getByRole('form', { name: 'Give' })
    await form.getByRole('button', { name: /A big pot/ }).click()
    await form.getByRole('button', { name: /^Give / }).click()
    await expect(form.getByText('Enter your name.')).toBeVisible()
    await form.getByLabel(/^Your name/).fill('Ada Giver')
    await form.getByLabel(/^Email/).fill(mail('ada'))
    await form.getByLabel(/may keep these details/).check()
    await noSidewaysScroll(guest)
    await guest.screenshot({ path: info.outputPath('give.png'), fullPage: true })
    await form.getByRole('button', { name: /^Give / }).click()
    await expect(guest.getByRole('heading', { name: 'One more step' })).toBeVisible()
    await expect(guest.getByText('Example Bank, account 12 34')).toBeVisible()
    await noSidewaysScroll(guest)

    // The gifts office sees the money, and writes down the cash of the day in one go.
    const [gift] = (await kitRequest<{ rows: { id: string }[] }>(office, '/api/records/charity.gift/find', 'POST', { filters: [{ field: 'appealId', operator: 'is', value: appeal }] })).rows
    await office.goto(`${origin}/r/charity.gift/${gift!.id}`)
    await office.getByRole('region', { name: 'This gift' }).getByRole('button', { name: 'It came' }).click()
    await office.getByRole('dialog').getByRole('button', { name: 'Save' }).click()
    await expect.poll(async () => (await values(office, 'charity.gift', gift!.id)).state).toBe('RECEIVED')
    await expect(guest.getByRole('heading', { name: 'Thank you, Ada Giver!' })).toBeVisible({ timeout: 15_000 })
    await office.goto(`${origin}/charity/take?for=appeal:${appeal}`)
    await office.getByRole('listitem', { name: 'Gift 1' }).getByLabel(/^Amount/).fill('12,50')
    await office.getByRole('button', { name: 'One more gift' }).click()
    await office.getByRole('listitem', { name: 'Gift 2' }).getByLabel(/^Amount/).fill('7.5')
    await office.getByRole('listitem', { name: 'Gift 2' }).getByLabel('Or a new name').fill('Bo Neighbour')
    await noSidewaysScroll(office)
    await office.screenshot({ path: info.outputPath('table.png'), fullPage: true })
    await office.getByRole('button', { name: 'Save', exact: true }).click()
    await expect(office.getByRole('status').filter({ hasText: 'Saved 2 gifts' })).toBeVisible()
    await guest.goto(`${origin}${new URL(give).pathname}/${appeal}`)
    await expect(guest.getByText('6% of')).toBeVisible()
    await expect(guest.getByText('Ada Giver')).toBeVisible()

    // Somebody asks for help. The manager agrees, and the accountant pays from the fund, but never more than is in it.
    await guest.goto(origin + new URL(help).pathname)
    await guest.getByLabel(/^What do you need/).fill('Food for two children until the end of the month')
    await guest.getByLabel(/^Your name/).fill('Maria Asks')
    await guest.getByLabel(/^Email/).fill(mail('maria'))
    await guest.getByLabel(/may keep these details/).check()
    await noSidewaysScroll(guest)
    await guest.getByRole('button', { name: 'Send it' }).click()
    await expect(guest.getByRole('heading', { name: 'We have your request' })).toBeVisible()
    const number = (await guest.getByRole('status').getByText(/^HLP-/).textContent())!
    const [request] = (await kitRequest<{ rows: { id: string }[] }>(worker, '/api/records/charity.help/find', 'POST', { filters: [{ field: 'number', operator: 'is', value: number }] })).rows
    await worker.goto(`${origin}/r/charity.help/${request!.id}`)
    await expect(worker.getByRole('button', { name: 'We help' })).toHaveCount(0)
    await manager.goto(`${origin}/r/charity.help/${request!.id}`)
    await manager.getByRole('button', { name: 'We help' }).click()
    const decide = manager.getByRole('dialog')
    await decide.getByLabel(/^Up to/).fill('100')
    await decide.getByLabel(/^From the fund/).selectOption(fund)
    await decide.getByRole('button', { name: 'Save' }).click()
    await expect(decide).toBeHidden()
    await accountant.goto(`${origin}/r/charity.help/${request!.id}`)
    await accountant.getByRole('button', { name: 'Give something' }).click()
    const pay = accountant.getByRole('dialog')
    await pay.getByLabel(/^What/).fill('Food voucher')
    await pay.getByLabel(/^Amount/).fill('90')
    await pay.getByRole('button', { name: 'Save' }).click()
    await expect(pay.getByText(/^Only .* is left in/)).toBeVisible()
    await pay.getByLabel(/^Amount/).fill('25')
    await pay.getByRole('button', { name: 'Save' }).click()
    await expect(pay).toBeHidden()
    await accountant.goto(`${origin}/r/charity.fund/${fund}`)
    // 40 and 12.50 and 7.50 came in, and 25 went out.
    await expect(accountant.getByRole('region', { name: 'Money in this fund' })).toContainText(/Left\D*35/)

    // A volunteer signs up, is welcomed, and takes a time. Afterwards the hours count.
    const shift = await create(coordinator, 'charity.shift', { name: unique('Cook lunch'), startsAt: hour(0.5), endsAt: hour(2.5), needed: 1, listed: true })
    const zoe = unique('Zoe')
    await guest.goto(origin + new URL(shifts).pathname)
    await noSidewaysScroll(guest)
    const join = guest.getByRole('form', { name: 'Become a volunteer' })
    await join.getByLabel(/^Your name/).fill(zoe)
    await join.getByLabel(/^Email/).fill(mail('zoe'))
    await join.getByLabel(/may keep these details/).check()
    await join.getByRole('button', { name: 'I want to help' }).click()
    await expect(guest.getByRole('status').filter({ hasText: 'Look in your mail' })).toBeVisible()
    const [volunteer] = (await kitRequest<{ rows: { id: string }[] }>(coordinator, '/api/records/charity.volunteer/find', 'POST', { filters: [{ field: 'name', operator: 'is', value: zoe }] })).rows
    await act(coordinator, 'charity.volunteer', volunteer!.id, 'accept')
    const { address } = await kitRequest<{ address: string }>(coordinator, `/api/charity/volunteers/${volunteer!.id}`)
    await guest.goto(origin + new URL(address).pathname)
    const card = guest.getByRole('listitem').filter({ hasText: String((await values(coordinator, 'charity.shift', shift)).name) })
    await card.getByRole('button', { name: 'I come' }).click()
    await expect(card.getByRole('button', { name: 'I cannot come' })).toBeVisible()
    await noSidewaysScroll(guest)
    await coordinator.goto(`${origin}/r/charity.shift/${shift}`)
    await coordinator.getByRole('region', { name: 'Who helps' }).getByRole('button', { name: 'Was here' }).click()
    await expect.poll(async () => Number((await values(coordinator, 'charity.volunteer', volunteer!.id)).hours)).toBe(2)
    await manager.goto(`${origin}/charity/today`)
    await expect(manager.getByRole('region', { name: 'Open appeals' })).toContainText(name)
    await noSidewaysScroll(manager)
    await manager.screenshot({ path: info.outputPath('today.png'), fullPage: true })
  } finally {
    for (const p of [manager, office, worker, coordinator, accountant, guest]) await p.context().close()
  }
})

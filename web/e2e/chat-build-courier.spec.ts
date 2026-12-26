import { createServer } from 'node:http'
import type { AddressInfo } from 'node:net'
import { expect, test } from '@playwright/test'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN, actionTimeout: 15_000 })

test('a visitor of another website chats with a colleague', async ({ page, browser }, info) => {
  test.setTimeout(120_000)
  const shot = (name: string) => `test-results/shots/${name}-${info.project.name}.png`
  await page.goto('/helpdesk/settings')
  const on = page.getByLabel('Customers can chat with us')
  await expect(on).toBeVisible()
  if (!(await on.isChecked())) { await on.check(); await page.getByRole('button', { name: 'Save' }).click() }
  const line = (await page.locator('code').filter({ hasText: 'chat-widget.js' }).textContent())!
  await page.goto('/helpdesk/chats')
  await expect(page.getByRole('list', { name: 'Chats' })).toBeVisible()

  const context = await browser.newContext({ ...info.project.use, storageState: undefined })
  const visitor = await context.newPage()
  // Another website, from the browser's point of view.
  const shop = createServer((_, answer) => answer.setHeader('Content-Type', 'text/html').end(`<html lang="en"><head><meta name="viewport" content="width=device-width"></head><body><h1>A lamp shop</h1>${line}</body></html>`))
  await new Promise<void>((done) => shop.listen(0, '127.0.0.1', done))
  const lamps = `http://127.0.0.1:${(shop.address() as AddressInfo).port}/lamps`
  await visitor.goto(lamps)
  await visitor.getByRole('button', { name: 'Chat with us' }).click()
  const chat = visitor.frameLocator('iframe')
  await expect(chat.getByText('We are here')).toBeVisible()
  const name = unique('Rima')
  await chat.getByRole('button', { name: 'Start the chat' }).click()
  await expect(chat.getByText('Enter your name.')).toBeVisible()
  await chat.getByLabel('Your name').fill(name)
  await chat.getByLabel('Email').fill('rima@example.test')
  await visitor.screenshot({ path: shot('chat-hello') })
  await chat.getByLabel('Your question').fill('Do you have a green lamp?')
  await chat.getByRole('button', { name: 'Start the chat' }).click()
  await expect(chat.getByRole('log')).toContainText('Do you have a green lamp?')

  await page.getByRole('button', { name: new RegExp(name) }).click()
  await expect(page.getByText(lamps).first()).toBeVisible()
  await page.getByLabel('Your answer').fill('Yes, two of them.')
  await expect(chat.getByText(/is typing/)).toBeVisible()
  await page.getByRole('button', { name: 'Send', exact: true }).click()
  await expect(chat.getByRole('log')).toContainText('Yes, two of them.')
  await visitor.screenshot({ path: shot('chat-window') })
  await noSidewaysScroll(page)
  await page.screenshot({ path: shot('chat-desk') })
  await chat.getByLabel('Your message').fill('Great, thank you')
  await chat.getByRole('button', { name: 'Send' }).click()
  await expect(page.getByRole('log')).toContainText('Great, thank you')
  await page.getByLabel('Your answer').fill('Bye!')
  await page.getByRole('button', { name: 'Send and end' }).click()
  await expect(chat.getByText('This chat has ended.')).toBeVisible()
  await context.close()
  shop.close()
})

test('a product is put together in a quote', async ({ page }, info) => {
  await page.goto('/')
  const unit = await create(page, 'catalogue.unit', { name: unique('Piece'), symbol: 'pc', decimals: 0 })
  const desk = unique('Desk'), build = unique('Our desk')
  const item = await create(page, 'catalogue.item', { kind: 'SERVICE', unitId: unit, name: desk, state: 'ACTIVE', salesPrice: 100 })
  await create(page, 'sales.build', {
    name: build, itemId: item,
    questions: [{ question: 'Top', kind: 'CHOICE' }, { question: 'Legs', kind: 'CHOICE' }, { question: 'Width', kind: 'NUMBER', least: 100, most: 200, step: 20, eachPrice: '0.5' }],
    choices: [{ question: 'Top', name: 'Oak', extra: 40 }, { question: 'Top', name: 'Glass' }, { question: 'Legs', name: 'Black' }, { question: 'Legs', name: 'White', extra: -5 }],
    rules: [{ choice: 'Oak', kind: 'ONLY_WITH', other: 'Black' }],
  })
  const customer = await create(page, 'contacts.contact', { name: unique('Buyer'), kind: 'PERSON', customer: true })
  const quote = await create(page, 'sales.quote', { contactId: customer, lines: [{ description: 'Advice', quantity: 1, price: 10 }] })
  await page.goto(`/r/sales.quote/${quote}`)
  await page.getByRole('button', { name: 'Put a product together' }).click()
  const dialog = page.getByRole('dialog')
  const product = dialog.getByLabel('Product')
  if (await product.count()) await product.selectOption({ label: build })
  await dialog.getByRole('button', { name: /^Oak/ }).click()
  await expect(dialog.getByText('Oak only goes with Black.')).toBeVisible()
  await dialog.getByRole('button', { name: /^Black/ }).click()
  await dialog.getByLabel('Width').fill('160')
  await expect(dialog.getByText('Price of one').locator('..')).toContainText('220')
  await page.screenshot({ path: `test-results/shots/build-${info.project.name}.png` })
  await dialog.getByRole('button', { name: 'Add to the quote' }).click()
  await expect(dialog).toHaveCount(0)
  await expect(page.getByText(`${desk}: Oak, Black, Width 160`).first()).toBeVisible()
})

test('a parcel goes with a courier, and a day is proposed', async ({ page }, info) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const day = await page.evaluate(async () => (await (await fetch('/api/delivery/board')).json()).today as string)
  const cheap = unique('Slow Boat'), courier = await create(page, 'delivery.courier', { name: cheap, usualDays: 4, trackUrl: 'https://cheap.example.test/{number}', charges: [{ upToKg: 5, charge: 0.01 }, { charge: 90 }] })
  const job = await create(page, 'delivery.job', { date: day, parcels: 1, weight: 2, recipient: unique('Anna Door'), address: '1 Upper Street, London N1', lat: '51.5362', lng: '-0.1033' })
  await page.goto(`/r/delivery.job/${job}`)
  const panel = page.getByRole('region', { name: 'Courier' })
  await panel.getByRole('button', { name: 'Compare couriers' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('radio', { name: new RegExp(cheap) }).check()
  await page.screenshot({ path: `test-results/shots/courier-${info.project.name}.png` })
  await dialog.getByRole('button', { name: 'Give the parcel' }).click()
  await expect(dialog).toHaveCount(0)
  await expect(panel).toContainText(cheap)
  await panel.getByRole('button', { name: 'Say how it ended' }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Save' }).click()
  await expect(panel.getByRole('button', { name: 'Say how it ended' })).toHaveCount(0)
  await page.screenshot({ path: `test-results/shots/courier-job-${info.project.name}.png`, fullPage: true })
  await page.goto(`/r/delivery.courier/${courier}`)
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/courier-account-${info.project.name}.png`, fullPage: true })

  // Its price would make it the cheapest for every later job.
  await page.getByRole('button', { name: 'Archive', exact: true }).click()
  const sure = page.getByRole('dialog').getByRole('button', { name: 'Archive' })
  if (await sure.isVisible().catch(() => false)) await sure.click()
  await expect(page.getByRole('button', { name: 'Restore' })).toBeVisible()
  await page.goto('/delivery/board')
  await page.getByRole('button', { name: /^Plan (the day|again)$/ }).click()
  await page.screenshot({ path: `test-results/shots/dayplan-ask-${info.project.name}.png` })
  await dialog.getByRole('button', { name: 'Make a proposal' }).click()
  await expect(dialog.getByRole('button', { name: 'Back' })).toBeVisible({ timeout: 30_000 })
  await page.screenshot({ path: `test-results/shots/dayplan-${info.project.name}.png` })
  await noSidewaysScroll(page)
})

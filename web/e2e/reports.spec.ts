import { expect, test } from '@playwright/test'
import { noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('a report is built, saved, put on a dashboard and opened to its records', async ({ page, isMobile }) => {
  test.setTimeout(120_000)
  const report = unique('Orders by state')
  await page.goto('/reports/build')
  await page.getByLabel('What is it about?').selectOption('sales.order')
  await page.getByRole('button', { name: 'Add a group' }).click()
  await page.getByLabel('Group 1', { exact: true }).selectOption('state')
  await expect(page.getByRole('columnheader', { name: 'State' })).toBeVisible()
  await noSidewaysScroll(page)
  await page.getByRole('button', { name: 'Save report' }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Save report' }).click()
  await expect(page.getByText('Enter a name.')).toBeVisible()
  await page.getByLabel('Name (required)').fill(report)
  await page.getByRole('dialog').getByRole('button', { name: 'Save report' }).click()
  await expect(page.getByRole('heading', { name: report })).toBeVisible()
  await expect(page.getByText('Last updated')).toBeVisible()
  // Each row leads to the records behind it.
  await page.locator('tbody a').first().click()
  await expect(page).toHaveURL(/filters=/)
  await expect(page.getByRole('button', { name: /Remove filter: State is/ })).toBeVisible()

  const board = unique('My board')
  await page.goto('/dashboards/sales')
  await expect(page.getByRole('region', { name: 'Orders', exact: true })).toBeVisible()
  await noSidewaysScroll(page)
  await page.getByRole('button', { name: 'More', exact: true }).click()
  await page.getByRole('menuitem', { name: 'New dashboard' }).click()
  await page.getByLabel('Name', { exact: true }).fill(board)
  for (const [kind, subject] of [['A number', 'Sales'], ['Bars over time', 'Sales'], ['A report', report]] as const) {
    await page.getByRole('button', { name: 'Add a part' }).click()
    await page.getByText(kind, { exact: true }).click()
    await page.getByRole('dialog').getByRole('combobox').selectOption({ label: subject })
    await page.getByRole('button', { name: 'Add', exact: true }).click()
  }
  // Size and place change with the keyboard too.
  const size = page.getByRole('button', { name: /^Size: 1 wide/ })
  await size.focus()
  await size.press('ArrowRight')
  await expect(page.getByRole('button', { name: /^Size: 2 wide, 1 high/ })).toBeVisible()
  await page.getByRole('button', { name: 'Move earlier' }).last().click()
  await page.getByRole('button', { name: 'Save dashboard' }).click()
  await expect(page.getByRole('heading', { name: board })).toBeVisible()
  await expect(page.getByRole('main').getByRole('region').nth(1)).toHaveAccessibleName(report)
  await page.getByRole('button', { name: 'Show Sales as a table' }).click()
  await expect(page.getByRole('columnheader', { name: 'Before' })).toBeVisible()
  // Both show sales, so each also says what it is.
  await expect(page.getByRole('region', { name: 'Sales, number', exact: true })).toBeVisible()
  if (!isMobile) {
    const chart = page.getByRole('region', { name: 'Sales, over time', exact: true })
    await page.getByRole('button', { name: 'Show Sales as a chart' }).click()
    await chart.getByRole('group').focus()
    await page.keyboard.press('ArrowRight')
    await expect(chart.getByRole('status')).toBeVisible()
  }
  await page.getByRole('button', { name: 'More', exact: true }).click()
  await page.getByRole('menuitem', { name: 'Remove' }).click()
  await page.getByRole('button', { name: 'Remove dashboard' }).click()
  await expect(page.getByRole('heading', { name: board })).toHaveCount(0)
})

test('a target, a report by email, the health check and undo', async ({ page }) => {
  await page.goto('/figures')
  const target = page.getByLabel(/^Target for Sales,/).first()
  await target.fill(String(1000 + Math.floor(Math.random() * 9000)))
  await target.blur()
  await expect(page.getByText('Target saved').first()).toBeVisible()

  await page.goto('/reports/sales.sales?by=ITEM')
  await page.getByRole('link', { name: 'Send by email' }).click()
  await page.getByLabel('How often').selectOption('DAILY')
  await page.getByRole('button', { name: 'Send it regularly' }).click()
  const mine = page.getByRole('listitem').filter({ hasText: 'Every morning' }).last()
  await expect(mine).toContainText('Sales')
  await mine.getByRole('button', { name: 'Stop' }).click()
  await expect(page.getByText('It is not sent any more').first()).toBeVisible()

  await page.goto('/health')
  await expect(page.getByText(/checks (found something|are fine)/)).toBeVisible()
  await noSidewaysScroll(page)

  const name = unique('To archive')
  const id = await page.evaluate(async (name) => {
    const token = document.cookie.split('; ').find((c) => c.startsWith('XSRF-TOKEN='))!.slice(11)
    const send = (path: string, body: unknown) => fetch(path, { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': token }, body: JSON.stringify(body) })
    const { id } = await (await send('/api/records/contacts.contact', { name, kind: 'PERSON' })).json()
    await send('/api/records/contacts.contact/bulk', { ids: [id], archived: true })
    return id as string
  }, name)
  await page.goto('/undo')
  await page.getByRole('button', { name: `Undo Contact ${name}` }).click()
  await page.getByRole('button', { name: 'Undo it' }).click()
  await expect(page.getByRole('button', { name: `Undo Contact ${name}` })).toHaveCount(0)
  await page.goto(`/r/contacts.contact/${id}`)
  await expect(page.getByRole('heading', { name })).toBeVisible()
})

test('a person adds and removes an alert on a figure', async ({ page }) => {
  await page.goto('/figures')
  await page.getByRole('button', { name: 'Add an alert' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('Figure').selectOption({ index: 1 })
  const title = (await dialog.getByLabel('Figure').locator('option:checked').textContent())!
  await dialog.getByRole('button', { name: 'Add alert' }).click()
  await expect(dialog.getByText('Enter the limit.')).toBeVisible()
  const limit = String(Math.floor(Math.random() * 900_000) + 100_000)
  await dialog.getByLabel('Limit').fill(limit)
  await dialog.getByRole('button', { name: 'Add alert' }).click()
  const row = page.getByRole('region', { name: 'Your alerts' }).getByRole('listitem').filter({ hasText: Number(limit).toLocaleString('en-US') })
  await expect(row).toContainText(title)
  await noSidewaysScroll(page)
  await row.getByRole('button', { name: /Remove/ }).click()
  await expect(row).toHaveCount(0)
})

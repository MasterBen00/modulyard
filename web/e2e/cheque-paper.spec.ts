import { expect, test } from '@playwright/test'
import { writeFileSync } from 'node:fs'
import { create, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('a cheque is printed on the paper of its bank', async ({ page }, info) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const bank = await create(page, 'accounting.account', { code: unique('9').replace(/\W/g, '').slice(0, 12), name: unique('Cheque bank'), kind: 'BANK' })
  const supplier = await create(page, 'contacts.contact', { name: unique('Paper & Co'), kind: 'ORGANISATION', supplier: true })
  const cheque = await create(page, 'accounting.cheque_out', { contactId: supplier, chequeNo: unique('No'), amount: 125400.5, bankId: bank })
  await page.goto(`/r/accounting.cheque_out/${cheque}`)
  await page.getByRole('link', { name: 'Set it up' }).click()
  await page.getByRole('button', { name: 'Save' }).first().click()
  await expect(page.getByRole('link', { name: 'Print a test' })).toBeVisible()
  await noSidewaysScroll(page)
  await page.screenshot({ path: `test-results/shots/cheque-paper-${info.project.name}.png` })
  const trial = await page.request.get((await page.getByRole('link', { name: 'Print a test' }).getAttribute('href'))!)
  expect(trial.ok()).toBe(true)
  writeFileSync(`test-results/shots/cheque-${info.project.name}.pdf`, await trial.body())
  await page.goto(`/r/accounting.cheque_out/${cheque}`)
  const print = await page.request.get((await page.getByRole('link', { name: 'Print on cheque paper' }).getAttribute('href'))!)
  expect(print.headers()['content-type']).toBe('application/pdf')
})

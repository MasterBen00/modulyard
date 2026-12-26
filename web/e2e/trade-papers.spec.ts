import { expect, test, type Page } from '@playwright/test'
import { SIGNED_IN, create, noSidewaysScroll, unique } from './help'

test.use({ storageState: SIGNED_IN })

const shot = (page: Page, name: string) => page.screenshot({ path: `test-results/shots/${name}-${page.viewportSize()!.width}.png`, fullPage: true })

test('an export invoice adds up and prints, and a paper of a supplier is accepted', async ({ page }) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible()
  const buyer = await create(page, 'contacts.contact', { name: unique('Buyer abroad'), kind: 'ORGANISATION', supplier: true })
  const id = await create(page, 'sales.export_invoice', { contactId: buyer, date: '2026-03-01', country: 'Norway', terms: 'CIF', termsPlace: 'Oslo', transport: 'SEA', freight: 90, insurance: 10, lines: [{ description: 'Chair', customsCode: '9401.61', origin: 'Bangladesh', quantity: 4, price: 250 }] })
  await page.goto(`/r/sales.export_invoice/${id}`)
  await page.getByRole('button', { name: 'It is ready', exact: true }).click()
  await expect(page.getByText('This paper is ready. Open it again to change it.')).toBeVisible()
  await expect(page.getByRole('main').getByText('1,100.00')).toBeVisible()
  await noSidewaysScroll(page)
  await shot(page, 'export')
  const list = await create(page, 'sales.packing_list', { contactId: buyer, date: '2026-03-01', lines: [{ pieces: 2, kind: 'BOX', contents: '2 chairs', net: 12, gross: 13.5, length: 100, width: 50, height: 80 }] })
  await page.goto(`/r/sales.packing_list/${list}`)
  await noSidewaysScroll(page)
  await shot(page, 'packing')
  const name = unique('Licence')
  const paper = await create(page, 'purchasing.supplier_paper', { name, contactId: buyer, kind: 'LICENCE', needed: true, expiresOn: '2099-01-01' })
  await page.goto(`/r/purchasing.supplier_paper/${paper}`)
  await page.getByRole('button', { name: 'Accept', exact: true }).click()
  await expect(page.getByRole('main').getByText('Accepted', { exact: true })).toBeVisible()
  await noSidewaysScroll(page)
})

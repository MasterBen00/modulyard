import { expect, test } from '@playwright/test'
import { create, dayAhead, noSidewaysScroll, SIGNED_IN, unique } from './help'

test.use({ storageState: SIGNED_IN })

test('a shipment from abroad goes its way', async ({ page }, info) => {
  await page.goto('/')
  const supplier = await create(page, 'contacts.contact', { name: unique('Far Lamps'), kind: 'ORGANISATION', supplier: true })
  const order = await create(page, 'purchasing.order', { contactId: supplier, lines: [{ description: 'Lamps', quantity: 10, price: 20 }] })
  await page.goto(`/r/purchasing.order/${order}`)
  await page.getByRole('button', { name: 'Place order' }).click()
  await page.getByRole('dialog').getByRole('button').last().click()
  await expect(page.getByRole('button', { name: 'Start a bill' })).toBeVisible()
  const id = await create(page, 'purchasing.shipment', { way: 'SEA', fromPlace: 'Shanghai', toPlace: 'Hamburg', orders: [{ orderId: order }], expectedOn: dayAhead(20), creditNumber: 'LC-77', shipBy: dayAhead(5), creditEndsOn: dayAhead(40), costs: [{ kind: 'FREIGHT', planned: 40 }] })
  await page.goto(`/r/purchasing.shipment/${id}`)
  const way = page.getByRole('region', { name: 'Way of the shipment' })
  await expect(way.getByText('Ship not later than')).toBeVisible()
  await noSidewaysScroll(page)
  await page.getByRole('button', { name: 'It is on the way' }).click()
  await expect(way.getByRole('listitem').filter({ hasText: 'On the way' })).toHaveAttribute('aria-current', 'step')
  await page.screenshot({ path: `test-results/shots/shipment-${info.project.name}.png`, fullPage: true })
})

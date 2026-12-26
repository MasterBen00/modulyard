import { expect, test } from 'vitest'
import { addItem, checked, couponProblem, discountOf, findCode, needsManager, newBill, priceOf, search, setQuantity, split, takeBack, totals } from './bill'
import type { Item, SavedReceipt } from './types'

const item = (more: Partial<Item> = {}): Item => ({
  id: 'a', name: 'Rice', code: '00123', variantOf: null, variant: null, hasVariants: false, category: 'Food',
  units: [{ id: 'kg', symbol: 'kg', decimals: 3, quantity: '1', price: null }, { id: 'bag', symbol: 'bag', decimals: 0, quantity: '25', price: '1900' }],
  prices: [{ from: '0', price: '80', list: false }, { from: '10', price: '75.5', list: true }], barcodes: [{ code: 'B-1', unitId: 'bag' }], taxGroupId: 't', taxPercent: '15', counted: true, tracking: null, ...more,
})

test('the price follows the quantity, and a pack has its own unless a list says more', () => {
  const [kg, bag] = item().units
  expect(priceOf(item(), kg!, '9.999', 2)).toBe('80')
  expect(priceOf(item(), kg!, '10', 2)).toBe('75.5')
  expect(priceOf(item(), bag!, '1', 2)).toBe('1887.50')
  expect(priceOf(item({ prices: [{ from: '0', price: '80', list: false }] }), bag!, '1', 2)).toBe('1900')
  expect(priceOf(item({ prices: [] }), kg!, '1', 2)).toBeNull()
})
test('the same item goes on one line, and its price changes with it', () => {
  const bill = newBill(true)
  const i = item()
  addItem(bill, i, i.units[0]!, '4', 2)
  addItem(bill, i, i.units[0]!, '6', 2)
  expect(bill.lines).toHaveLength(1)
  expect(bill.lines[0]).toMatchObject({ quantity: '10', price: '75.5', list: '75.5' })
  setQuantity(bill.lines[0]!, '2', i, 2, false)
  expect(bill.lines[0]!.price).toBe('80')
  expect(totals(bill, 2, '1')).toMatchObject({ net: '139.13', tax: '20.87', rounding: '0.00', total: '160.00' })
})
test('labels of a shop scale carry the weight', () => {
  // 29 + 00123 + 01250 grams and its check digit
  const code = [...Array(10).keys()].map((d) => `290012301250${d}`).find(checked)!
  expect(findCode([item()], code, '29')).toMatchObject({ quantity: '1.25', unit: { id: 'kg' } })
  expect(findCode([item()], code, null)).toBeNull()
  expect(findCode([item()], `${code.slice(0, 12)}${(Number(code[12]) + 1) % 10}`, '29')).toBeNull()
  expect(findCode([item()], 'B-1', '29')).toMatchObject({ unit: { id: 'bag' } })
  expect(findCode([item({ code: 'Ab' })], 'aB', null)?.quantity).toBe('1')
})
test('a manager is asked for a big discount and for returns', () => {
  const bill = newBill(true)
  const i = item()
  const l = addItem(bill, i, i.units[0]!, '1', 2)
  l.discount = '10'
  expect(needsManager(bill, '10', true)).toBe(false)
  l.discount = '10.01'
  expect(needsManager(bill, '10', true)).toBe(true)
  l.discount = null
  l.price = '71.99'
  expect(needsManager(bill, '10', true)).toBe(true)
  bill.lines = []
  const receipt = { taxIncluded: true, lines: [{ id: 'x', itemId: 'a', unitId: 'kg', description: 'Rice', quantity: '3', left: '2', price: '80', discount: null, taxGroupId: 't', taxPercent: '15', amount: '240' }] } as unknown as SavedReceipt
  takeBack(bill, receipt, [{ id: 'x', quantity: '2', damaged: false }])
  expect(needsManager(bill, '10', true)).toBe(true)
  expect(needsManager(bill, '10', false)).toBe(false)
  expect(totals(bill, 2, null).total).toBe('-160.00')
})
test('a split bill has everything of the first one', () => {
  const bill = newBill(true)
  const i = item()
  const l = addItem(bill, i, i.units[0]!, '3', 2)
  const next = split(bill, { [l.id]: '1' })
  expect([bill.lines[0]!.quantity, next.lines[0]!.quantity]).toEqual(['2', '1'])
  split(bill, { [l.id]: '2' })
  expect(bill.lines).toHaveLength(0)
})
test('search needs every word', () => {
  const all = [item(), item({ id: 'b', name: 'Brown rice', code: 'X9' })]
  expect(search(all, 'rice').map((i) => i.id)).toEqual(['a', 'b'])
  expect(search(all, 'rice x9').map((i) => i.id)).toEqual(['b'])
  expect(search(all, ' ')).toEqual([])
})
test('a code comes on top of the discount, and leaves returns and gift cards alone', () => {
  const bill = newBill(true)
  const i = item({ prices: [{ from: '0', price: '100', list: false }], taxPercent: null, taxGroupId: null })
  addItem(bill, i, i.units[0]!, '1', 2).discount = '10'
  const card = addItem(bill, i, i.units[0]!, '3', 2, true)
  card.price = '50'
  expect(card).toMatchObject({ quantity: '1', list: null })
  expect(card.card).toMatch(/^[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}$/)
  const winter = { id: 'w', code: 'W', name: 'Winter', percent: '20', startsOn: '2026-12-01', endsOn: '2026-12-31', minimum: '100' }
  bill.coupon = winter
  expect(bill.lines.map((l) => discountOf(l, winter))).toEqual(['28', null])
  expect(totals(bill, 2, null).total).toBe('122.00')
  expect(couponProblem(bill, winter, '2026-12-31')).toBe('')
  expect(couponProblem(bill, winter, '2027-01-01')).toContain('not valid')
  expect(couponProblem(bill, { ...winter, minimum: '101' }, '2026-12-31')).toContain('too little')
})

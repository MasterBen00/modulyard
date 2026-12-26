import { expect, test } from 'vitest'
import { needsStaff, withGift } from './self'
import type { Item } from './types'

const item = (more: Partial<Item> = {}) => ({ id: 'a', category: 'Tea', tracking: null, ...more }) as Item

test('customers add ordinary goods alone', () => {
  expect(needsStaff(item(), true, false, null, [])).toBe(null)
  expect(needsStaff(item(), true, false, null, ['Wine'])).toBe(null)
})
test('staff look at some things first', () => {
  expect(needsStaff(item({ category: 'Wine' }), true, false, null, ['Wine'])).toBe('look')
  expect(needsStaff(item({ category: 'Wine' }), false, false, null, ['Wine'])).toBe('till')
  expect(needsStaff(item({ tracking: 'SERIAL' }), true, false, null, [])).toBe('till')
  expect(needsStaff(item(), true, true, null, [])).toBe('till')
  expect(needsStaff(item(), true, false, 'a', [])).toBe('till')
})
test('a gift card pays what it can', () => {
  expect(Number(withGift('30', '50').left)).toBe(0)
  expect(Number(withGift('30', '12.5').left)).toBe(17.5)
})

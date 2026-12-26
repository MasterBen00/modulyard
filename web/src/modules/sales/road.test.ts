import { expect, test } from 'vitest'
import { apply, search, type Item, type Made, type Phone } from './road'

const item = (id: string, name: string, code: string | null = null): Item => ({ id, name, code, unit: 'pc', price: null })
const items = [item('1', 'Green tea'), item('2', 'Black tea', 'BT-1'), item('3', 'Cup')]

test('items are found by words in any order, and by code', () => {
  expect(search(items, 'tea').map((i) => i.id)).toEqual(['1', '2'])
  expect(search(items, 'tea bla').map((i) => i.id)).toEqual(['2'])
  expect(search(items, 'bt-1').map((i) => i.id)).toEqual(['2'])
  expect(search(items, 'tea', 1)).toHaveLength(1)
  expect(search(items, '  ')).toEqual([])
})
test('a visit counts once on the phone', () => {
  const phone: Phone = { company: 'Us', today: '2026-01-05', days: [], customers: [], items, done: [] }
  const made: Made = { key: 'k', contactId: 'c', roundId: null, at: '', result: 'CLOSED', note: null, lines: [] }
  const once = apply(phone, 'k', made)
  expect(once.done).toEqual([{ key: 'k', contactId: 'c', result: 'CLOSED', order: null }])
  expect(apply(once, 'k', made)).toBe(once)
})

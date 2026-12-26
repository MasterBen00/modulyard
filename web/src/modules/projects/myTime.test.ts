import { expect, test } from 'vitest'
import { apply, hoursOf, quarters, type Entry, type Phone } from './myTime'

test('hours can be typed in the usual ways', () => {
  expect(['1:30', '1.5', '1,5', ' 2 ', '0:20'].map(hoursOf)).toEqual(['1.5', '1.5', '1.5', '2', '0.33'])
  expect(['', '0', '25', '1:75', 'two'].map(hoursOf)).toEqual([null, null, null, null, null])
})
test('the clock gives quarters of an hour', () => {
  const at = (minutes: number) => quarters(0, minutes * 60_000)
  expect([1, 7, 8, 52, 53, 9999].map(at)).toEqual(['0.25', '0.25', '0.25', '0.75', '1', '24'])
})
test('an entry that arrived is not shown twice', () => {
  const entry: Entry = { key: 'a', date: '2026-01-05', projectId: 'p', taskId: null, hours: '1', note: null, state: 'DRAFT' }
  const phone: Phone = { company: 'Us', today: '2026-01-06', projects: [], entries: [{ ...entry, key: 'b', date: '2026-01-06' }] }
  const next = apply(phone, 'a', entry)
  expect(next.entries.map((e) => e.key)).toEqual(['b', 'a'])
  expect(apply(next, 'a', entry)).toBe(next)
})

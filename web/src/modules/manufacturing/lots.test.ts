import { expect, test } from 'vitest'
import { clock, following, readLots } from './lots'

test('numbers are read from lines and commas, each once', () => {
  expect(readLots(' A1\nA2, A3;A1\n\n')).toEqual(['A1', 'A2', 'A3'])
  expect(readLots('')).toEqual([])
})

test('the next numbers keep their zeros', () => {
  expect(following('SN-009', 3)).toEqual(['SN-009', 'SN-010', 'SN-011'])
  expect(following('99', 2)).toEqual(['99', '100'])
  expect(following('ABC', 2)).toEqual([])
})

test('the clock shows hours and minutes', () => {
  expect(clock('2026-01-01T10:00:00Z', Date.parse('2026-01-01T11:05:59Z'))).toBe('1:05')
  expect(clock('2026-01-01T10:00:00Z', Date.parse('2026-01-01T09:59:00Z'))).toBe('0:00')
})

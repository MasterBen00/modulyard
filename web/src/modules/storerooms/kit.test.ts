import { expect, test } from 'vitest'
import { across, amount, firstMonth, spaced } from './kit'

test('the first month is paid by days', () => {
  expect(firstMonth('310', '2027-01-01')).toBe(310)
  expect(firstMonth('310', '2027-01-31')).toBe(10)
  expect(firstMonth(100, '2028-02-15')).toBe(51.72)
  expect(firstMonth(1000, '2027-04-11', 0)).toBe(667)
})
test('codes, amounts and the width of the plan', () => {
  expect(spaced('12345678')).toBe('1234 5678')
  expect(amount(' 12,5 ')).toBe('12.5')
  expect(amount('')).toBeNull()
  expect(across([])).toBe(1)
  expect(across([{ column: 3 }, { column: 2 }])).toBe(3)
})

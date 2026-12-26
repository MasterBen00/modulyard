import { expect, test } from 'vitest'
import { monthDays } from './month'

test('covers the month in whole weeks from Monday', () => {
  const days = monthDays('2026-12')
  expect(days[0]).toBe('2026-11-30')
  expect(days.at(-1)).toBe('2027-01-03')
  expect(monthDays('2027-02')).toHaveLength(28)
})

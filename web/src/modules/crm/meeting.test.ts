import { expect, test } from 'vitest'
import { dayName, dayOf, timeOf } from './meeting'

test('a time belongs to the day of whoever looks', () => {
  expect(dayOf('2026-12-24T20:30:00Z', 'Asia/Dhaka')).toBe('2026-12-25')
  expect(timeOf('2026-12-24T20:30:00Z', 'Asia/Dhaka')).toBe('02:30')
  expect(dayOf('2026-12-24T20:30:00Z', 'America/New_York')).toBe('2026-12-24')
  expect(dayName('2026-12-25')).toMatch(/^Fri,? 25 Dec$/)
})

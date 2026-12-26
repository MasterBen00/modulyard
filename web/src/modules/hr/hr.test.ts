import { expect, test } from 'vitest'
import { days, hours, monday, plus, week, weekday } from './hr'

test('days move over months and leap years without a time zone', () => {
  expect(plus('2028-02-28', 1)).toBe('2028-02-29')
  expect(plus('2027-01-01', -1)).toBe('2026-12-31')
  expect(monday('2027-01-03')).toBe('2026-12-28')
  expect(monday('2027-01-04')).toBe('2027-01-04')
  expect(week('2026-12-28')).toHaveLength(7)
  expect(weekday('2027-01-04')).toBe('Mon')
})

test('minutes read as hours', () => {
  expect(hours(450)).toBe('7:30')
  expect(hours(5)).toBe('0:05')
  expect(days('1.0')).toBe('1 day')
  expect(days('0.5')).toBe('0.5 days')
})

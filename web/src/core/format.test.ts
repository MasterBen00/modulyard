import { beforeEach, expect, test } from 'vitest'
import { formatDate, formatMoment, formatMoney, formatNumber, fromWallClock, toWallClock } from './format'
import { me, type Me } from './session'

beforeEach(() => {
  me.value = { company: { currencyCode: 'BDT', numberFormat: 'south_asian', dateFormat: 'dd/MM/yyyy', timeZone: 'Asia/Dhaka' } } as Me
})

test('groups by lakh and crore only when the company asks for it', () => {
  expect(formatMoney('12345678.5')).toBe('1,23,45,678.50')
  me.value!.company!.numberFormat = 'standard'
  expect(formatMoney('12345678.5')).toBe('12,345,678.50')
})
test('does not round large exact amounts', () => {
  me.value!.company!.numberFormat = 'standard'
  expect(formatNumber('9999999999999.123456')).toBe('9,999,999,999,999.123456')
})
test('dates never shift, and moments use the company time zone', () => {
  expect(formatDate('2026-01-31')).toBe('31/01/2026')
  expect(formatMoment('2026-12-31T19:30:00Z')).toBe('01/01/2027, 01:30')
})

test('the wall clock goes there and back, also when the clocks change', () => {
  expect(fromWallClock('2026-01-31T09:30', 'Asia/Dhaka')).toBe('2026-01-31T03:30:00.000Z')
  expect(toWallClock('2026-01-31T03:30:00Z', 'Asia/Dhaka')).toBe('2026-01-31T09:30')
  for (const at of ['2026-03-28T23:30', '2026-03-29T04:00', '2026-10-25T04:00']) expect(toWallClock(fromWallClock(at, 'Europe/Berlin'), 'Europe/Berlin')).toBe(at)
  expect(fromWallClock('')).toBeNull()
})

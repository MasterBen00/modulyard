import { expect, test } from 'vitest'
import { addDays, clock, hoursShown, minuteOf, mondayOf, nowIn } from './times'

test('days never shift', () => {
  expect(addDays('2026-12-31', 1)).toBe('2027-01-01')
  // The clocks change on this day in London and New York.
  expect(addDays('2027-03-28', 1)).toBe('2027-03-29')
  expect(mondayOf('2026-12-27')).toBe('2026-12-21')
  expect(mondayOf('2026-12-21')).toBe('2026-12-21')
})
test('minutes and clock times', () => {
  expect(clock(570)).toBe('09:30')
  expect(clock(1440)).toBe('24:00')
  expect(minuteOf('14:05')).toBe(845)
  expect(nowIn('Asia/Dhaka').day).toMatch(/^\d{4}-\d\d-\d\d$/)
})
test('the calendar shows whole hours around everything', () => {
  expect(hoursShown([{ from: 545, to: 780 }, { from: 840, to: 1025 }])).toEqual({ from: 540, to: 1080 })
  expect(hoursShown([])).toEqual({ from: 540, to: 1020 })
})

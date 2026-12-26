import { expect, test } from 'vitest'
import { daysFrom, share, span } from './schedule'

test('days go over the end of a month', () => {
  expect(daysFrom('2027-01-30', 3)).toEqual([{ day: '2027-01-30', week: 6 }, { day: '2027-01-31', week: 7 }, { day: '2027-02-01', week: 1 }])
})
test('a bar is cut at both ends', () => {
  expect(span('2027-01-01', '2027-01-02', '2027-01-01', 4)).toEqual({ left: '0%', width: '50%' })
  expect(span('2026-12-01', '2027-01-01', '2027-01-01', 4)).toEqual({ left: '0%', width: '25%' })
  expect(span('2027-01-05', '2027-01-06', '2027-01-01', 4)).toBeUndefined()
  expect(span('2026-12-01', '2026-12-02', '2027-01-01', 4)).toBeUndefined()
})
test('how full a day is', () => {
  const centre = { hours: '8', load: [{ day: '2027-01-01', minutes: '240' }] }
  expect(share(centre, '2027-01-01')).toBe(0.5)
  expect(share(centre, '2027-01-02')).toBe(0)
})

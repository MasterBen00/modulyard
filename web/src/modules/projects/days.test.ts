import { expect, test } from 'vitest'
import { addDays, asTree, clock, daysBetween, mondayOf, readHours } from './days'

test('weeks start on Monday, also across a year', () => {
  expect(mondayOf('2026-12-24')).toBe('2026-12-21')
  expect(mondayOf('2027-01-03')).toBe('2026-12-28')
  expect(mondayOf('2026-12-21')).toBe('2026-12-21')
  expect(addDays('2026-12-28', 6)).toBe('2027-01-03')
  expect(daysBetween('2026-02-27', '2026-03-02')).toBe(3)
})

test('hours can be typed as a clock or a number', () => {
  expect(['1:30', '1,5', '1.5', '0:20', '.25', '', '8'].map(readHours)).toEqual(['1.5', '1.5', '1.5', '0.33', '0.25', '0', '8'])
  expect(['a', '1:75', '-2', '1.234', '1:2'].map(readHours)).toEqual([null, null, null, null, null])
  expect(clock(3725)).toBe('01:02:05')
})

test('parts of a task come right under it', () => {
  const task = (id: string, startsOn: string | null, partOf: string | null = null) => ({ id, partOf, startsOn, dueOn: null })
  expect(asTree([task('late part', '2026-03-09', 'a'), task('b', '2026-03-01'), task('a', '2026-03-02'), task('part', '2026-03-03', 'a'), task('lost', null, 'gone')]).map((t) => `${t.depth} ${t.id}`))
    .toEqual(['0 b', '0 a', '1 part', '1 late part', '0 lost'])
})

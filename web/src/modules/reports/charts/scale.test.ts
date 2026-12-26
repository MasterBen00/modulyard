import { expect, test } from 'vitest'
import { fitting, ticks } from './scale'

test('an axis has round numbers, holds every value and starts at zero', () => {
  expect(ticks([12, 87])).toEqual([0, 25, 50, 75, 100])
  expect(ticks([-40, 90])).toEqual([-50, 0, 50, 100])
  expect(ticks([0.12, 0.31])).toEqual([0, 0.1, 0.2, 0.3, 0.4])
  expect(ticks([0, 0])).toEqual([0, 1])
  for (const high of [1, 3, 7, 99, 101, 12_345, 1_000_000]) expect(ticks([high]).at(-1)).toBeGreaterThanOrEqual(high)
})

test('labels that do not fit are left out, never the last', () => {
  expect([...fitting(12, 1000, 60)]).toHaveLength(12)
  const few = fitting(31, 300, 60)
  expect(few.size).toBeLessThanOrEqual(6)
  expect(few.has(30)).toBe(true)
})

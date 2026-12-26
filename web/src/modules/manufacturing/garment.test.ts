import { expect, test } from 'vitest'
import { balance, cutPlan, split } from './garment'

test('sizes add up to the total', () => {
  expect(split(100, [1, 1, 1])).toEqual([34, 33, 33])
  expect(split(10, [30, 50, 20])).toEqual([3, 5, 2])
  expect(split(7, [0, 0])).toEqual([4, 3])
})
test('every piece is cut once', () => {
  for (const wanted of [[100, 200, 100], [37, 11, 0, 5], [1], [1000, 999]]) {
    const lays = cutPlan(wanted, 4, 80)
    expect(wanted.map((_, i) => lays.reduce((a, l) => a + l.layers * l.ratio[i]!, 0))).toEqual(wanted)
    for (const l of lays) { expect(l.layers).toBeLessThanOrEqual(80); expect(l.ratio.reduce((a, b) => a + b, 0)).toBeLessThanOrEqual(4) }
  }
  expect(cutPlan([50, 100, 50], 4, 80)).toEqual([{ layers: 50, ratio: [1, 2, 1] }])
})
test('people go where the work is', () => {
  const line = balance([2, 6, 1], 5)
  expect(line.stations.map((s) => s.people)).toEqual([1, 3, 1])
  expect(line.perHour).toBe(30)
  const small = balance([2, 6, 1], 2)
  expect(small.stations.map((s) => s.steps)).toEqual([[0], [1, 2]])
  expect(balance([], 3).perHour).toBe(0)
})

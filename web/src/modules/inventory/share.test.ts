import { expect, test } from 'vitest'
import { fairly, inOrder } from './share'

const want = (wanted: number, least = 0) => ({ wanted, least })

test('a fair share gives everything away and never too much', () => {
  expect(fairly([want(10), want(10), want(10)], 10, 0)).toEqual([4, 3, 3])
  expect(fairly([want(2), want(8)], 100, 0)).toEqual([2, 8])
  expect(fairly([want(10), want(10, 9)], 10, 0)).toEqual([1, 9])
  expect(fairly([want(1), want(1), want(1)], 1, 2)).toEqual([0.34, 0.33, 0.33])
  expect(fairly([], 5, 0)).toEqual([])
})

test('the first in the list comes first, but picked goods stay', () => {
  expect(inOrder([want(8), want(8)], 10, 0)).toEqual([8, 2])
  expect(inOrder([want(8), want(8, 5)], 10, 0)).toEqual([5, 5])
})

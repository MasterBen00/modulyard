import { expect, test } from 'vitest'
import { moved, pieces } from './blocks'

test('only bold and safe links mean something in a text', () => {
  expect(pieces('Hi **you** and [us](https://example.com/a?b=1)!')).toEqual([{ text: 'Hi ' }, { text: 'you', bold: true }, { text: ' and ' }, { text: 'us', link: 'https://example.com/a?b=1' }, { text: '!' }])
  expect(pieces('[x](javascript:alert)')).toEqual([{ text: 'x' }])
  expect(pieces('<b>no</b>')).toEqual([{ text: '<b>no</b>' }])
})

test('a block moves without losing another', () => {
  expect(moved(['a', 'b', 'c'], 0, 2)).toEqual(['b', 'c', 'a'])
  expect(moved(['a', 'b'], 0, -1)).toEqual(['a', 'b'])
})

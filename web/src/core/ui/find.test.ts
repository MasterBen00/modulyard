import { expect, it } from 'vitest'
import { matches } from './find'

it('finds words in any order', () => {
  expect(matches('order late', 'Late deliveries', 'Each order that')).toBe(true)
  expect(matches('order invoice', 'Late deliveries', 'Each order that')).toBe(false)
  expect(matches('  ', 'Anything', null)).toBe(true)
})

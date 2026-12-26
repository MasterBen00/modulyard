import { expect, test } from 'vitest'
import { suggest, type Waiting } from './rounds'

const one = (id: string, ...places: string[]): Waiting => ({ id, order: null, contact: null, date: null, urgent: false, steps: places.length, places })

test('the first delivery leads and near ones join it', () => {
  expect(suggest([one('a', 'A1', 'A2'), one('b', 'Z9'), one('c', 'A2')], 2)).toEqual(['a', 'c'])
  expect(suggest([one('a', 'A1'), one('b', 'Z9')], 5)).toEqual(['a', 'b'])
  expect(suggest([], 5)).toEqual([])
})

import { expect, test } from 'vitest'
import { lineNote, lotProblem, split } from './lots'
import type { Item } from './types'

const item = (tracking: Item['tracking']) => ({ tracking, units: [{ id: 'one', quantity: '1' }, { id: 'pair', quantity: '2' }] }) as Item
const line = (quantity: string, unitId = 'one', returnsLine: string | null = null) => ({ quantity, unitId, returnsLine })

test('numbers are split and counted once', () => expect(split(' A1, a1\nB2 ;; ')).toEqual(['a1', 'B2']))
test('every piece needs its serial number', () => {
  expect(lotProblem(line('1'), item('SERIAL'), [])).toBe('Enter the serial number.')
  expect(lotProblem(line('1', 'pair'), item('SERIAL'), ['A'])).toBe('Enter 2 serial numbers. There is 1.')
  expect(lotProblem(line('-1', 'one', 'x'), item('SERIAL'), ['A'])).toBe('')
})
test('a batch is only needed when it comes back', () => {
  expect(lotProblem(line('5'), item('BATCH'), [])).toBe('')
  expect(lotProblem(line('5'), item('BATCH'), ['A', 'B'])).toBe('Use one line for each batch.')
  expect(lotProblem(line('-5', 'one', 'x'), item('BATCH'), [])).toBe('Enter the batch that comes back.')
  expect(lotProblem(line('5'), item(null), [])).toBe('')
})
test('the note on paper', () => {
  expect(lineNote({ note: 'Gift', lots: ['A', 'B'] })).toBe('Gift, No. A, B')
  expect(lineNote({ note: null })).toBeNull()
})

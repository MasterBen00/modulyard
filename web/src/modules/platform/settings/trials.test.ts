import { expect, test } from 'vitest'
import { difference, differs, type Line } from './trials'

const line = (real: string | null, copy: string | null, better: Line['better'] = 'MORE'): Line => ({ key: 'k', module: 'm', title: 't', about: '', kind: 'MONEY', better, real, copy })

test('a higher figure is good only where more is better', () => {
  expect(difference(line('100', '120.00'))).toEqual({ amount: 20, good: true })
  expect(difference(line('100', '120', 'LESS'))).toEqual({ amount: 20, good: false })
  expect(difference(line('100', '100.0'))).toEqual({ amount: 0, good: null })
})
test('nothing is made up when a figure is missing', () => {
  expect(difference(line(null, '5'))).toBeNull()
  expect(differs(line(null, '5'))).toBe(true)
  expect(differs(line(null, null))).toBe(false)
  expect(differs(line('5', '5.00'))).toBe(false)
})

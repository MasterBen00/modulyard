import { expect, test } from 'vitest'
import { add, compare, handedOver, line, multiply, round, rounding, short, subtract, typed } from './money'

// The same figures as AccountingSumsTest on the server.
test('a line gives exactly what the server gives', () => {
  expect(line('2', '115', null, '15', true, 2)).toEqual({ shown: '230.00', net: '200.00', tax: '30.00' })
  expect(line('3', '9.99', '10', '7.5', false, 2)).toEqual({ shown: '26.97', net: '26.97', tax: '2.02' })
  expect(line('-1', '0.5', null, '10', true, 2)).toEqual({ shown: '-0.50', net: '-0.45', tax: '-0.05' })
  expect(line('1', '2.5', null, null, true, 0)).toEqual({ shown: '3', net: '3', tax: '0' })
  expect(line('-1', '2.5', null, null, true, 0).shown).toBe('-3')
  expect(line('1.234', '45.67', '0', '0', true, 2).shown).toBe('56.36')
})
test('numbers never pick up errors', () => {
  expect(add('0.1', '0.2')).toBe('0.3')
  expect(subtract('9007199254740993.01', '0.02')).toBe('9007199254740992.99')
  expect(multiply('1.1', '1.1')).toBe('1.21')
  expect(compare('10', '9.99')).toBe(1)
  expect(compare('1.0', '1')).toBe(0)
  expect(round('1.005', 2)).toBe('1.01')
  expect(short('2.500')).toBe('2.5')
  expect(short('100')).toBe('100')
})
test('totals end on the step', () => {
  expect(rounding('10.48', '1')).toBe('-0.48')
  expect(rounding('10.5', '1')).toBe('0.5')
  expect(rounding('10.52', '0.05')).toBe('-0.02')
  expect(rounding('-10.5', '1')).toBe('-0.5')
  expect(rounding('7', null)).toBe('0')
})
test('typed amounts', () => {
  expect(typed('1,250.50')).toBe('1250.50')
  expect(typed('12,5')).toBe('12.5')
  expect(typed('abc')).toBeNull()
  expect(typed('')).toBeNull()
  expect(handedOver('230.00')).toEqual(['230.00', '240', '250', '300', '400'])
})

import { expect, test } from 'vitest'
import { apply, type Order, type Phone } from './myWork'

const order = { id: '1', state: 'OPEN', askPayer: '2027-01-01', checks: [], parts: [], hoursToday: '0', result: null, cause: null } as unknown as Order
const phone: Phone = { company: 'Us', today: '2026-01-05', orders: [order], items: [] }

test('the phone shows work that has not arrived yet, and hours only on their own day', () => {
  const started = apply(phone, '1', { work: { step: 'START', at: '' } })
  expect(started.orders[0]).toMatchObject({ state: 'STARTED', askPayer: null })
  expect(apply(started, '1', { work: { step: 'SAVE', at: '', day: '2026-01-05', hours: '2' } }).orders[0]!.hoursToday).toBe('2')
  expect(apply(started, '1', { work: { step: 'SAVE', at: '', day: '2026-01-04', hours: '2' } }).orders[0]!.hoursToday).toBe('0')
  expect(apply(started, '1', { work: { step: 'FINISH', at: '' } }).orders).toEqual([])
})

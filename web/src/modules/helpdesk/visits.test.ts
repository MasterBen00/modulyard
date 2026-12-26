import { expect, test } from 'vitest'
import { apply, type Phone, type Visit } from './visits'

const visit = (id: string): Visit => ({ id, number: id, title: 'Lamp', customer: null, phone: null, address: 'Road 1', startsAt: null, minutes: 60, state: 'PLANNED', memberId: null, member: null, needsSign: false, instructions: null, report: null, steps: [], parts: [] })
const phone: Phone = { company: 'Us', today: '2026-01-05', visits: [visit('1'), visit('2')] }

test('work shows at once, a photo changes nothing, and a finished visit leaves the list', () => {
  const work = { at: '2026-01-05T10:00:00Z', steps: [], parts: [{ text: 'Bulb', quantity: '2' }], report: 'New bulb' }
  const there = apply(phone, '2', { work: { ...work, state: 'WORKING' } })
  expect(there.visits[1]).toMatchObject({ state: 'WORKING', report: 'New bulb' })
  expect(there.visits[0]).toBe(phone.visits[0])
  expect(phone.visits[1]!.state).toBe('PLANNED')
  expect(apply(there, '2', { photo: 'AAAA' })).toBe(there)
  expect(apply(there, '2', { work: { ...work, state: 'DONE' } }).visits.map((v) => v.id)).toEqual(['1'])
})

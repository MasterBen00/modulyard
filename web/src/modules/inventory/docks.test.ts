import { expect, test } from 'vitest'
import { note, type Visit } from './docks'

const at = Date.parse('2026-03-02T10:00:00Z')
const visit = (more: Partial<Visit>): Visit => ({ id: '1', dock: 'd', number: 'DCK-1', purpose: 'IN', state: 'PLANNED', startsAt: '2026-03-02T09:30:00Z', minutes: 60, contact: null, vehicle: null, papers: 0, loaded: 0, arrivedAt: null, ...more })

test('tells who is late and who waits', () => {
  expect(note(visit({}), at)).toBe('30 minutes late')
  expect(note(visit({ startsAt: '2026-03-02T09:50:00Z' }), at)).toBe('')
  expect(note(visit({ state: 'ARRIVED', arrivedAt: '2026-03-02T09:00:00Z' }), at)).toBe('Waits for 30 minutes')
  expect(note(visit({ state: 'ARRIVED', arrivedAt: '2026-03-02T09:55:00Z', startsAt: '2026-03-02T11:00:00Z' }), at)).toBe('')
  expect(note(visit({ state: 'DONE' }), at)).toBe('')
})

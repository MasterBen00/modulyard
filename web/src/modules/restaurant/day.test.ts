import { expect, test } from 'vitest'
import { freeNow, hours, place, rooms, type Day, type Party, type Spot } from './day'

const spot = (id: string, area: string | null = null, order = false): Spot => ({ id, name: id, area, seats: 4, walkIns: false, about: null, order })
const party = (tables: string[], state: string, from: string): Party => ({ id: from, number: '1', guest: 'Ada', important: false, phone: null, people: 2, state, channel: 'PHONE', occasion: null, allergies: null, wishes: null, note: null, from, to: from, seatedAt: null, tables, visits: 0, missed: 0, late: false, deposit: null, paid: '0', event: null })

test('a party stands at its time, and never outside the picture', () => {
  expect(place('2027-01-05T18:00:00Z', '2027-01-05T20:00:00Z', '2027-01-05T17:00:00Z', '2027-01-05T21:00:00Z')).toEqual({ left: '25.000%', width: '50.000%' })
  expect(place('2027-01-05T20:00:00Z', '2027-01-05T23:00:00Z', '2027-01-05T17:00:00Z', '2027-01-05T21:00:00Z')).toEqual({ left: '75.000%', width: '25.000%' })
  expect(hours('2027-01-05T17:00:00Z', '2027-01-05T20:00:00Z')).toHaveLength(3)
})
test('tables stay together by room', () => {
  expect(rooms([spot('a', 'Inside'), spot('b', 'Terrace'), spot('c', 'Inside')]).map((r) => [r.name, r.tables.length])).toEqual([['Inside', 2], ['Terrace', 1]])
})
test('a table is free now when nobody sits there or comes soon', () => {
  const now = Date.parse('2027-01-05T18:00:00Z')
  const day = { tables: [spot('sat'), spot('soon'), spot('later'), spot('gone'), spot('till', null, true)], parties: [party(['sat'], 'SEATED', '2027-01-05T17:00:00Z'), party(['soon'], 'BOOKED', '2027-01-05T18:30:00Z'), party(['later'], 'BOOKED', '2027-01-05T20:30:00Z'), party(['gone'], 'DONE', '2027-01-05T17:00:00Z')] } as unknown as Day
  expect(freeNow(day, now).map((t) => t.id)).toEqual(['later', 'gone'])
})

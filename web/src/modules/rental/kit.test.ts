import { expect, test } from 'vitest'
import { lanes, spot, sideBySide } from './kit'

test('times that overlap get their own line', () => {
  const at = (from: string, until: string | null) => ({ from: `2026-06-0${from}T00:00:00Z`, until: until && `2026-06-0${until}T00:00:00Z` })
  expect(lanes([at('3', '5'), at('1', '4'), at('5', null), at('4', '6')]).map((l) => l.lane)).toEqual([0, 1, 0, 1])
})

test('a short day is as wide as the others', () => {
  // The clocks go forward on the second day, so it has 23 hours.
  const days = ['2026-03-28T00:00:00Z', '2026-03-29T00:00:00Z', '2026-03-29T23:00:00Z']
  expect(spot('2026-03-28T12:00:00Z', days)).toBe(25)
  expect(spot('2026-03-29T11:30:00Z', days)).toBe(75)
  expect(spot('2026-03-01T00:00:00Z', days)).toBe(0)
  expect(spot(null, days)).toBe(100)
})

test('photos of the same thing stand beside each other', () => {
  const photo = (id: string, about: string | null) => ({ id, kind: 'PHOTO' as const, about })
  const hand = (kind: 'OUT' | 'BACK', pictures: ReturnType<typeof photo>[]) => ({ id: kind, kind, at: '2026-01-01T10:00:00Z', person: null, pictures })
  const all = [hand('OUT', [photo('a', 'Saw'), photo('b', null)]), hand('BACK', [photo('c', 'Saw'), photo('d', 'Drill')])]
  const ids = (sides: { before: { id: string }[]; after: { id: string }[] }[]) => sides.map((g) => [g.before.map((p) => p.id), g.after.map((p) => p.id)])
  expect(ids(sideBySide(all))).toEqual([[['a'], ['c']], [['b'], []], [['b'], ['d']]])
  expect(ids(sideBySide(all, 'Drill'))).toEqual([[['b'], ['d']]])
})

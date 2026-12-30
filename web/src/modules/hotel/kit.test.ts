import { describe, expect, it } from 'vitest'
import { lanes, nights, place, plus } from './kit'

describe('the room board', () => {
  it('counts nights over the change of a month', () => {
    expect(plus('2026-02-27', 2)).toBe('2026-03-01')
    expect(nights('2026-12-30', '2027-01-02')).toBe(3)
  })
  it('lets one guest leave and another come on the same day', () => {
    const one = place('2026-06-01', 10, '2026-06-02', '2026-06-04')!
    const two = place('2026-06-01', 10, '2026-06-04', '2026-06-05')!
    expect(one.left).toBe(15)
    expect(one.left + one.width).toBe(two.left)
  })
  it('cuts what is outside', () => {
    expect(place('2026-06-10', 5, '2026-06-01', '2026-06-08')).toBeNull()
    expect(place('2026-06-10', 5, '2026-06-20', '2026-06-22')).toBeNull()
    expect(place('2026-06-10', 5, '2026-06-01', '2026-06-30')).toEqual({ left: 0, width: 100, before: true, after: true })
    expect(place('2026-06-10', 5, '2026-06-08', '2026-06-10')).toMatchObject({ left: 0, width: 10 })
  })
  it('puts stays that touch in one line, and stays that overlap in two', () => {
    const s = (arrival: string, departure: string) => ({ arrival, departure })
    expect(lanes([s('2026-06-03', '2026-06-05'), s('2026-06-01', '2026-06-03'), s('2026-06-02', '2026-06-04')]).map((l) => l.length)).toEqual([2, 1])
  })
})

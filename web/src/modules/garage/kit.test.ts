import { describe, expect, it } from 'vitest'
import { agreed, areas, clockOf, colourOf, dayAfter, dropped, fuel, hours, moment, numberOf, time } from './kit'

describe('car workshop', () => {
  it('knows what a measured value means', () => {
    expect([1.5, 1.6, 2, 3, 3.1].map((v) => colourOf(v, '3', '1.6'))).toEqual(['RED', 'RED', 'AMBER', 'AMBER', 'GREEN'])
    // Water in brake fluid: more is worse.
    expect([1, 2, 3].map((v) => colourOf(v, '2', '3'))).toEqual(['GREEN', 'AMBER', 'RED'])
    expect(colourOf(1, null, null)).toBeNull()
    expect(colourOf(null, '3', '1')).toBeNull()
    expect(colourOf(1, null, '2')).toBe('RED')
  })
  it('reads numbers with a point or a comma', () => {
    expect(['2,5', ' 2.5 ', '', '7'].map(numberOf)).toEqual([2.5, 2.5, null, 7])
    expect(numberOf('two')).toBeNaN()
    expect(numberOf('-1')).toBeNaN()
  })
  it('puts lines under the parts of the car', () => {
    expect(areas([{ area: 'Tyres', n: 1 }, { area: null, n: 2 }, { area: 'Tyres', n: 3 }]).map((a) => [a.name, a.lines.length])).toEqual([['Tyres', 2], ['More', 1]])
  })
  it('shows the open hours, and more when it must', () => {
    expect(hours('08:00', '17:30', [])).toEqual({ from: 480, to: 1080 })
    expect(hours('08:00', '17:00', [{ from: 430, to: 1100 }])).toEqual({ from: 420, to: 1140 })
    expect(clockOf(dropped(0.5, { from: 480, to: 1080 }))).toBe('13:00')
    expect(dropped(2, { from: 480, to: 1080 })).toBe(1080)
    expect(dayAfter('2026-12-31', 1)).toBe('2027-01-01')
    expect(time(95)).toBe('1 h 35 min')
  })
  it('adds up only what was agreed', () => {
    expect(agreed([{ id: 'a', price: '0.1' }, { id: 'b', price: '0.2' }, { id: 'c', price: '9' }, { id: 'd', price: null }], { a: 'YES', b: 'YES', c: 'LATER', d: 'YES' })).toBe(0.3)
  })
  it('says times in the zone of the workshop', () => {
    expect(moment('2026-03-01T20:00:00Z', 'Asia/Dhaka')).toBe('Monday 2 March, 02:00')
    expect([0, 3, 8, null].map(fuel)).toEqual(['empty', '3/8', 'full', ''])
  })
})

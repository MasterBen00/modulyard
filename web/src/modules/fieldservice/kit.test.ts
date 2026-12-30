import { describe, expect, it } from 'vitest'
import { clockOf, dayAfter, dropped, hours, minutesOf, mondayOf, open, rows, stepOf, time, wayTo } from './kit'

describe('field service', () => {
  it('counts with the clock', () => {
    expect(minutesOf('08:30')).toBe(510)
    expect(clockOf(510)).toBe('08:30')
    expect([45, 60, 95].map(time)).toEqual(['45 min', '1 h', '1 h 35 min'])
  })
  it('knows the days', () => {
    expect(dayAfter('2026-12-31', 1)).toBe('2027-01-01')
    expect(mondayOf('2026-12-30')).toBe('2026-12-28')
    expect(mondayOf('2026-12-28')).toBe('2026-12-28')
    expect(mondayOf('2027-01-03')).toBe('2026-12-28')
  })
  it('shows the hours that are needed', () => {
    expect(hours([])).toEqual({ from: 480, to: 1020 })
    expect(hours([{ from: 450, to: 1090 }])).toEqual({ from: 420, to: 1140 })
  })
  it('puts a drop on a quarter of an hour', () => {
    const day = { from: 480, to: 1080 }
    expect(dropped(0, day)).toBe(480)
    expect(dropped(0.51, day)).toBe(780)
    expect(dropped(7, day)).toBe(1080)
  })
  it('draws visits that meet under each other', () => {
    expect(rows([{ from: 540, to: 600 }, { from: 570, to: 630 }, { from: 600, to: 660 }])).toEqual([0, 1, 0])
  })
  it('finds the way', () => {
    expect(wayTo({ lat: '23.79', lng: '90.41', address: 'x' })).toContain('23.79%2C90.41')
    expect(wayTo({ lat: null, lng: null, address: '1 Lake Road' })).toContain('1%20Lake%20Road')
    expect(wayTo({ lat: null, lng: null, address: null })).toBeNull()
  })
  it('says what is still to answer', () => {
    expect(open([{ text: 'Tight', must: true, result: null, note: null }, { text: 'Clean', must: false, result: null, note: null }])).toEqual(['Tight'])
    expect(['ASKED', 'DONE', 'CANCELLED'].map(stepOf)).toEqual([0, 4, -1])
  })
})

import { describe, expect, it } from 'vitest'
import { amountOf, day, newRow, ofYear, reached, sent, total, used, when, withTax } from './kit'

describe('charity', () => {
  it('reads amounts with a point or a comma', () => {
    expect(['12.5', '12,50', '1,200', '1,200.50', '1 200', "1'200"].map(amountOf)).toEqual([12.5, 12.5, 1200, 1200.5, 1200, 1200])
    expect(['', '0', '-5', 'ten', '1.2.3'].map(amountOf)).toEqual([null, null, null, null, null])
  })
  it('counts what a bank adds to the goal, and stops the bar when it is full', () => {
    expect(reached('40', '30', '1000')).toEqual({ percent: 7, bar: 7.000000000000001 })
    expect(reached(1500, 0, 1000)).toEqual({ percent: 150, bar: 100 })
    expect(reached(5, 0, null).percent).toBe(0)
  })
  it('sends each line to the right place', () => {
    const r = { ...newRow(), amount: '10', to: 'grant:g1', name: ' Ada ' }
    expect(sent(r)).toMatchObject({ name: 'Ada', amount: 10, grantId: 'g1', appealId: null, fundId: null })
    expect(sent({ ...r, to: '' })).toMatchObject({ grantId: null, appealId: null, fundId: null })
    expect(used(newRow())).toBe(false)
    expect(total([r, { ...r, amount: '0.2' }, { ...r, amount: '0.1' }, newRow()])).toBe(10.3)
  })
  it('puts the gifts of a year in order', () => {
    expect(ofYear([{ date: '2026-05-01' }, { date: '2026-01-02' }, { date: '2025-12-31' }], 2026).map((g) => g.date)).toEqual(['2026-01-02', '2026-05-01'])
    expect(withTax(100.1, '25')).toBe(25.03)
  })
  it('says days and times in the zone of the charity', () => {
    expect(day('2026-03-01')).toBe('1 March 2026')
    expect(when('2026-03-01T20:00:00Z', '2026-03-01T22:30:00Z', 'Asia/Dhaka')).toBe('Monday 2 March, 02:00 to 04:30')
  })
})

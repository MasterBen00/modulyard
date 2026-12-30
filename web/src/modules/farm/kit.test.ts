import { describe, expect, it } from 'vitest'
import { ago, days, longDay, numberOf, part, rows, span } from './kit'

describe('farm', () => {
  it('reads numbers with a point or a comma', () => { expect(['2,5', '', 'x', 7].map(numberOf)).toEqual([2.5, null, -1, 7]) })
  it('draws a planting inside its year', () => {
    expect(span('2026-01-01', '2026-12-31', 2026)).toEqual({ left: 0, width: 100 })
    const winter = span('2025-10-01', '2026-01-31', 2026)
    expect(winter.left).toBe(0)
    expect(winter.width).toBeCloseTo(31 / 365 * 100)
    expect(span('2026-12-01', null, 2026).left + span('2026-12-01', null, 2026).width).toBeCloseTo(100)
  })
  it('puts plantings that overlap below each other', () => {
    const r = rows([{ n: 'b', from: '2026-04-01', to: '2026-06-01' }, { n: 'a', from: '2026-03-01', to: '2026-04-15' }, { n: 'c', from: '2026-05-01', to: null }])
    expect(r.map((x) => x.map((y) => y.n))).toEqual([['a', 'c'], ['b']])
  })
  it('says how much is in, and when', () => {
    expect([part('50', '200'), part('300', '200'), part('5', null)]).toEqual([25, 100, null])
    expect(days('2026-02-27', '2026-03-02')).toBe(3)
    expect(['2026-03-01', '2026-02-28', '2026-02-20', '2026-03-02', '2026-03-05'].map((d) => ago(d, '2026-03-01'))).toEqual(['today', 'yesterday', '9 days ago', 'tomorrow', 'in 4 days'])
    expect(longDay('2026-03-01')).toBe('1 March 2026')
  })
})

import { describe, expect, it } from 'vitest'
import { fitting, priceOf, stepOf, targets, time, waits, type Fault } from './kit'

const fault = (id: string, kind: string, model: string | null, price: string, parts = '0') => ({ id, kind, model, price, parts, name: id, minutes: null }) as Fault

describe('repair shop', () => {
  it('knows where a card may go', () => {
    expect(targets('BOOKED')).toEqual(['RECEIVED', 'CHECKING'])
    expect(targets('READY')).toEqual([])
    expect(targets('WORKING')).toContain('READY')
    expect(targets('WORKING')).not.toContain('BOOKED')
  })
  it('writes times', () => {
    expect([45, 60, 95].map(time)).toEqual(['45 min', '1 h', '1 h 35 min'])
    expect([0, 1, 4].map(waits)).toEqual(['since today', 'since 1 day', 'since 4 days'])
  })
  it('offers what fits the model and adds up', () => {
    const all = [fault('screen', 'phone', 'X12', '40', '60'), fault('clean', 'phone', null, '20'), fault('chain', 'bike', null, '18')]
    expect(fitting(all, 'phone', 'Nova X12 Pro').map((f) => f.id)).toEqual(['screen', 'clean'])
    expect(fitting(all, 'phone', 'Z1').map((f) => f.id)).toEqual(['clean'])
    expect(priceOf(all, ['screen', 'clean'])).toBe(120)
  })
  it('shows the customer how far it is', () => {
    expect(['BOOKED', 'QUOTED', 'PARTS', 'READY'].map(stepOf)).toEqual([-1, 1, 3, 4])
  })
})

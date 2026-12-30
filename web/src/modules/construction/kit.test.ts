import { describe, expect, it } from 'vitest'
import { percent, sections, spot, together } from './kit'

describe('construction', () => {
  it('adds up the parts of an estimate and leaves out extras nobody chose', () => {
    const line = { quantity: '10', cost: '40', price: '50' }
    expect(sections([{ ...line, section: 'Walls' }, { ...line, section: 'Walls', optional: true }, { ...line, section: 'Roof', optional: true, chosen: true }, line])).toEqual([
      { name: 'Walls', price: 500, cost: 400, extras: 500 }, { name: 'Roof', price: 500, cost: 400, extras: 0 }, { name: 'Work', price: 500, cost: 400, extras: 0 },
    ])
  })
  it('knows where a drawing was touched', () => {
    expect(spot({ x: 150, y: 70 }, { left: 100, top: 20, width: 200, height: 100 })).toEqual({ x: 0.25, y: 0.5 })
    expect(spot({ x: 0, y: 500 }, { left: 100, top: 20, width: 200, height: 100 })).toEqual({ x: 0, y: 1 })
  })
  it('counts what the client ticks', () => {
    const extras = [{ id: 'a', value: 100, optional: true }, { id: 'b', value: 30, optional: true }, { id: 'c', value: 5, optional: false }]
    expect(together(1000, extras, ['b', 'c'])).toBe(1030)
  })
  it('compares only with something', () => {
    expect(percent('25', '200')).toBe(13)
    expect(percent(5, 0)).toBeNull()
  })
})

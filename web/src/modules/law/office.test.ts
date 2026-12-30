import { describe, expect, it } from 'vitest'
import { active, day, options, shift, split, words } from './office'

describe('Law office forms and calendar', () => {
  it('steps across month, year and leap day boundaries', () => {
    expect(shift('2028-02-28', 2)).toBe('2028-03-01')
    expect(shift('2027-01-02', -7)).toBe('2026-12-26')
    expect(day('2028-02-29')).toBe('29 Feb 2028')
  })

  it('preserves amount text and drops blank optional fields', () => {
    expect(words(' 100.50 ')).toBe('100.50')
    expect(words('  ')).toBeNull()
    expect(words(true)).toBeNull()
    expect(split(' Mira Das, \n Mira Sen\n')).toEqual(['Mira Das', 'Mira Sen'])
  })

  it('distinguishes ongoing matters from inquiries and completed matters', () => {
    expect(['ASKED', 'OPEN', 'WAITING', 'CLOSED', 'DECLINED'].filter(active)).toEqual(['OPEN', 'WAITING'])
    expect(options({ CLIENT: 'Client', WITNESS: 'Witness' })).toEqual([{ id: 'CLIENT', name: 'Client' }, { id: 'WITNESS', name: 'Witness' }])
  })
})

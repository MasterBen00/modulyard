import { describe, expect, it } from 'vitest'
import { clean, decide, inOrder, price, rows, span, type Guest } from './kit'

const guest = (code: string, more: Partial<Guest> = {}): Guest => ({ id: code, code, name: 'Ada', buyer: 'Ada', number: 'TIX-1', kind: 'Adult', seat: null, state: 'VALID', cameAt: null, today: false, toPay: null, ...more })

describe('events', () => {
  it('adds the fee once, and only when something costs money', () => {
    const kinds = [{ id: 'a', price: '0.1' }, { id: 'b', price: '0' }]
    expect(price(kinds, [{ kind: 'a', places: 3, seats: [] }], '2').total).toBe(2.3)
    expect(price(kinds, [{ kind: 'b', places: 3, seats: [] }], '2').total).toBe(0)
  })
  it('counts tickets in the order of the picks', () => {
    expect(inOrder([{ id: 'a', name: 'Adult' }, { id: 'b', name: 'Child' }], [{ kind: 'b', places: 1, seats: [] }, { kind: 'a', places: 2, seats: [] }])).toEqual(['Child', 'Adult', 'Adult'])
  })
  it('names seats by row and number', () => {
    expect(rows({ kind: 'SEATS', seatRows: 2, seats: 2, letters: true, missing: 'a1' })).toEqual([[null, 'A2'], ['B1', 'B2']])
    expect(rows({ kind: 'SEATS', seatRows: 1, seats: 2, letters: false })).toEqual([['1-1', '1-2']])
    expect(rows({ kind: 'SEATS', seatRows: 28, seats: 1 })[27]).toEqual(['AB1'])
    expect(rows({ kind: 'FREE', places: 5 } as object)).toEqual([])
  })
  it('reads a code from a typed text or an address', () => {
    expect(clean(' https://x.test/pass/1/abcd-efgh-jkmn ')).toBe('ABCD-EFGH-JKMN')
    expect(clean('abcdefghjkmn')).toBe('ABCD-EFGH-JKMN')
  })
  it('decides at the door without a connection', () => {
    const door = { daily: false, guests: [guest('AAAA-AAAA-AAAA'), guest('BBBB-BBBB-BBBB', { state: 'USED', cameAt: 'x' }), guest('CCCC-CCCC-CCCC', { toPay: '5' })] }
    expect(decide(door, [], 'aaaaaaaaaaaa').result).toBe('IN')
    expect(decide(door, [{ code: 'AAAA-AAAA-AAAA', at: 'y', anyway: false }], 'aaaaaaaaaaaa')).toMatchObject({ result: 'AGAIN', before: 'y' })
    expect(decide(door, [], 'BBBB-BBBB-BBBB').result).toBe('AGAIN')
    expect(decide({ ...door, daily: true }, [], 'BBBB-BBBB-BBBB').result).toBe('IN')
    expect(decide(door, [], 'CCCC-CCCC-CCCC').result).toBe('PAY')
    expect(decide(door, [], 'CCCC-CCCC-CCCC', true).result).toBe('IN')
    expect(decide(door, [], 'DDDD-DDDD-DDDD').result).toBe('UNKNOWN')
  })
  it('shows the clock of the place', () => {
    expect(span('2027-01-12T18:00:00Z', '2027-01-12T20:00:00Z', 'Asia/Dhaka')).toBe('Wednesday, 13 January 2027, 00:00 to 02:00')
  })
})

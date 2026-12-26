import { expect, test } from 'vitest'
import { count, type Scanned } from './scan'

const scanned = (more: Partial<Scanned> = {}): Scanned => ({ kind: 'ITEM', item: 'a', itemName: 'Tea', unit: 'piece', unitName: 'Piece', quantity: '1', lot: null, tracking: 'NONE', location: null, locationName: null, ...more })
const receipt = { type: 'inventory.receipt', field: 'received' } as const

test('a carton counts as its pieces on a line in pieces, and as one on a line in cartons', () => {
  const lines = [{ itemId: 'a', unitId: 'piece', quantity: '24', received: '0' }]
  expect(count(receipt, lines, scanned({ unit: 'carton', quantity: '24' }), null)).toBe(0)
  expect(lines[0]!.received).toBe('24')
  expect(count(receipt, lines, scanned(), null)).toBe('Everything of Tea is here already.')
  const cartons = [{ itemId: 'a', unitId: 'carton', quantity: '2', received: '0' }]
  count(receipt, cartons, scanned({ unit: 'carton', quantity: '24' }), null)
  expect(cartons[0]!.received).toBe('1')
})

test('a serial number counts once', () => {
  const lines = [{ itemId: 'a', unitId: 'piece', quantity: '2', received: '0', lots: null as string[] | null }]
  const one = scanned({ kind: 'LOT', lot: 'S1', tracking: 'SERIAL' })
  expect(count(receipt, lines, scanned({ tracking: 'SERIAL' }), null)).toBe('Scan the serial number of Tea.')
  expect(count(receipt, lines, one, null)).toBe(0)
  expect(count(receipt, lines, one, null)).toBe('S1 was already scanned.')
  expect(lines[0]).toMatchObject({ received: '1', lots: ['S1'] })
})

test('counting looks at the place someone stands at', () => {
  const lines = [{ itemId: 'a', locationId: 'x', counted: null }, { itemId: 'a', locationId: 'y', counted: '3' }]
  expect(count({ type: 'inventory.stock_count', field: 'counted' }, lines, scanned(), 'y')).toBe(1)
  expect(lines[1]!.counted).toBe('4')
  expect(count(receipt, lines, scanned({ item: 'b' }), null)).toBe('Tea is not on this list.')
})

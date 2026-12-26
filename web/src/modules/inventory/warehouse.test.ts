import { expect, test } from 'vitest'
import type { Scanned } from './scan'
import { apply, scan, type Doc, type Phone } from './warehouse'

const is = (more: Partial<Scanned>): Scanned => ({ kind: 'ITEM', item: 'a', itemName: 'Lamp', unit: 'u', unitName: 'Piece', quantity: '1', lot: null, tracking: 'NONE', location: null, locationName: null, ...more }) as Scanned
const doc = (type: Doc['type'], lots: string[] = []): Doc => ({ id: '1', type, number: 'X', who: null, order: null, date: '2026-01-01', mayFinish: true, places: [], lines: [{ itemId: 'a', itemName: 'Lamp', unitId: 'u', unitName: 'Piece', quantity: '3', done: '0', lots }] })

test('a pack counts its pieces and never more than expected', () => {
  const d = doc('inventory.receipt')
  const phone: Phone = { docs: [d], codes: [{ code: 'PACK', scanned: is({ unit: 'p', quantity: '2' }) }] }
  expect(scan(phone, d, d.lines, 'pack', null).bad).toBe(false)
  expect(d.lines[0]!.done).toBe('2')
  expect(scan(phone, d, d.lines, 'pack', null).bad).toBe(true)
  expect(scan(phone, d, d.lines, 'other', null).bad).toBe(true)
})

test('a new serial number is taken while receiving, not while picking', () => {
  const item = is({ tracking: 'SERIAL' })
  for (const [type, bad] of [['inventory.receipt', false], ['inventory.delivery', true]] as const) {
    const d = doc(type)
    expect(scan({ docs: [d], codes: [] }, d, d.lines, 'S-9', item).bad).toBe(bad)
    expect(d.lines[0]!.lots).toEqual(bad ? [] : ['S-9'])
  }
})

test('finished work leaves the list', () => {
  const phone: Phone = { docs: [doc('inventory.delivery')], codes: [] }
  const lines = [{ itemId: 'a', before: '0', done: '2', lots: [] }]
  expect(apply(phone, '1', { type: 'inventory.delivery', finish: false, lines }).docs[0]!.lines[0]!.done).toBe('2')
  expect(apply(phone, '1', { type: 'inventory.delivery', finish: true, lines }).docs).toEqual([])
  expect(phone.docs[0]!.lines[0]!.done).toBe('0')
})

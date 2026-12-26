import { expect, test } from 'vitest'
import { tree, type Pack } from './packages'

const pack = (id: string, insideId: string | null, kind = 'BOX'): Pack => ({ id, number: id, kind, state: 'OPEN', insideId, weight: null, volume: null, size: null, contents: [] })

test('packages stand right under the one they are in', () => {
  const rows = tree([pack('a', 'p'), pack('b', null), pack('p', null, 'PALLET'), pack('c', 'a')])
  expect(rows.map((r) => [r.pack.id, r.level, r.kind])).toEqual([['b', 0, 'Box'], ['p', 0, 'Pallet'], ['a', 1, 'Box'], ['c', 2, 'Box']])
})

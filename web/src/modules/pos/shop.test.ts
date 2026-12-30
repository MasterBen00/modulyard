import { expect, test } from 'vitest'
import { atShop, itemsOn } from './shop'
import type { Start } from './types'

const start = {
  settings: { maxDiscount: '10', returnsByManagers: true, receiptNote: 'Thank you' }, favourites: [{ itemId: 'a', name: 'Tea' }], methods: [{ id: 'cash' }, { id: 'card' }],
  tills: [{ id: 'one', shop: null }, { id: 'two', shop: { priceList: null, maxDiscount: '0', returnsByManagers: false, receiptNote: null, buttons: [{ itemId: 'b', name: 'Cup' }], methods: ['card'] } }],
} as unknown as Start

test('a till without rules of its own works like everywhere', () => {
  expect(atShop(start, 'one')).toBe(start)
  expect(atShop(start, undefined)).toBe(start)
})

test('the rules of the shop win, and what they leave out stays', () => {
  const at = atShop(start, 'two')
  expect(at.settings).toMatchObject({ maxDiscount: '0', returnsByManagers: false, receiptNote: 'Thank you' })
  expect(at.favourites.map((f) => f.name)).toEqual(['Cup'])
  expect(at.methods.map((m) => m.id)).toEqual(['card'])
})

test('new prices begin on their day, also without a connection', () => {
  const kept = { items: [{ id: 'a' }], later: { from: '2026-05-10', items: [{ id: 'b' }] } } as never
  expect(itemsOn(kept, '2026-05-09')[0]!.id).toBe('a')
  expect(itemsOn(kept, '2026-05-10')[0]!.id).toBe('b')
  expect(itemsOn({ items: [{ id: 'a' }] } as never, '2026-05-10')[0]!.id).toBe('a')
  expect(itemsOn(null, '2026-05-10')).toEqual([])
})

import { expect, test } from 'vitest'
import { atShop } from './shop'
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

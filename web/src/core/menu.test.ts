import { beforeEach, expect, test } from 'vitest'
import { menu } from './menu'
import { can, canAll, me, type Me } from './session'

const person = (more: Partial<Me>) => ({ owner: false, operator: false, permissions: {}, modules: ['platform', 'pos'], off: ['hotel'], ...more }) as Me
beforeEach(() => { me.value = null })

test('a part that is turned off is closed for owners too', () => {
  me.value = person({ owner: true })
  expect([can('pos.sale.view'), can('hotel.booking.view'), can('own.tool.view'), can('owner'), can('operator'), canAll('hotel.booking.view')]).toEqual([true, false, true, true, false, false])
})
test('others need the permission as well', () => {
  me.value = person({ permissions: { 'pos.sale.view': 'OWN', 'hotel.booking.view': 'ALL' } })
  expect([can('pos.sale.view'), canAll('pos.sale.view'), can('pos.sale.edit'), can('hotel.booking.view'), can('owner')]).toEqual([true, false, false, false, false])
})
test('the menu shows no screens of a part that is turned off', () => {
  me.value = person({ owner: true })
  const titles = menu([]).map((s) => s.title)
  expect(titles).toContain('Point of sale')
  expect(titles).toContain('Developer')
  expect(titles).not.toContain('Hotel')
  me.value = person({ owner: true, off: [] })
  expect(menu([]).map((s) => s.title)).toContain('Hotel')
})

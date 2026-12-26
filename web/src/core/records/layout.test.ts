import { expect, test } from 'vitest'
import { places, rows, type Place } from './layout'
import type { Field } from './types'

const field = (name: string, kind = 'TEXT') => ({ name, kind }) as Field
const place = (name: string, more: Partial<Place> = {}): Place => ({ heading: null, field: name, wide: false, hidden: false, ...more })
const heading = (text: string): Place => ({ heading: text, field: null, wide: false, hidden: false })

test('without a layout the fields keep their order', () => {
  expect(rows([field('a'), field('b', 'LONG_TEXT')], null).map((r) => [r.key, r.wide])).toEqual([['a', false], ['b', true]])
})
test('order, headings and hidden fields', () => {
  const layout = [heading('First'), place('b', { wide: true }), heading('Empty'), place('a', { hidden: true }), heading('Last'), place('gone'), place('c')]
  expect(rows([field('a'), field('b'), field('c')], layout).map((r) => r.heading ?? r.key)).toEqual(['First', 'b', 'Last', 'c'])
  expect(rows([field('a')], layout)).toEqual([])
})
test('a new field comes last', () => {
  expect(places([field('new'), field('a')], [place('a')]).map((p) => p.field)).toEqual(['a', 'new'])
})

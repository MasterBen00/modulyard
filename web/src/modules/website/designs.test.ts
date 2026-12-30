import { expect, test } from 'vitest'
import { choices, chosen, designs, dressed, letters, type Look } from './designs'

const none = { headings: null, width: 'FULL', top: null, menu: null, cards: null, pictures: null, row: 'TWO', space: null, buttons: null, paper: null, foot: null, size: null, still: true, loose: false, news: 'Free delivery', newsTo: '/shop' }
const look: Look = { design: 'CLEAN', color: '#0b6cff', font: 'MODERN', corners: 'SOFT', look: 'LIGHT', logo: 'x', looks: none }

test('a design brings its own look and keeps the news', () => {
  const next = { ...look, ...dressed(look, designs[1]!) }
  expect(next).toMatchObject({ design: 'FASHION', corners: 'SQUARE', logo: 'x', look: 'LIGHT', looks: { headings: 'ELEGANT', width: null, row: null, news: 'Free delivery', newsTo: '/shop', still: true } })
})
test('only letters that exist are used, and choices are counted', () => {
  for (const d of designs) for (const name of [d.font, d.headings ?? 'MODERN']) expect(Object.keys(letters)).toContain(name)
  expect(chosen(look)).toBe(2)
  expect(new Set(choices.map((c) => c.name)).size).toBe(12)
})

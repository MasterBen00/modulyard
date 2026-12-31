import { readFileSync } from 'node:fs'
import { expect, test } from 'vitest'
import { contrast, file, hexOf, seen, variables } from './look'

test('a colour stays the same there and back', () => {
  for (const hex of ['#0b6cff', '#ff0000', '#777777', '#000000', '#ffffff', '#123456']) expect(hexOf(seen(hex))).toBe(hex)
  expect(contrast('#000000', '#ffffff')).toBeCloseTo(21)
})

test('whatever colour is chosen, buttons and links can be read', () => {
  for (const color of ['#0b6cff', '#ffeb00', '#ffffff', '#000000', '#00e676', '#b71c1c', '#ff4081', '#9e9e9e', '#5d4037']) {
    for (const flat of [true, false]) {
      const { all, dark } = variables({ color, corners: 0.25, flat, grey: 'tinted' })
      for (const name of ['--button-from', '--button-to', '--button-over', '--color-yard-600']) expect(contrast(all[name]!, '#ffffff'), `${color} ${name}`).toBeGreaterThanOrEqual(4.5)
      expect(contrast(all['--color-yard-400']!, dark['--panel']!), `${color} in the dark`).toBeGreaterThanOrEqual(4.5)
    }
  }
})

test('a colour that can be read already is kept', () => {
  expect(variables({ color: '#b71c1c', corners: 0, flat: true, grey: 'plain' }).all['--color-yard-600']).toBe('#b71c1c')
})

test('the file has every shade once', () => {
  const text = file({ color: '#0b6cff', corners: 0.5, flat: false, grey: 'plain' })
  expect(text.match(/--color-yard-\d+: #[0-9a-f]{6};/g)).toHaveLength(11)
  expect(text).toContain('--ui-radius: 0.5rem;')
})

test('white text can be read on the buttons of the look that is used', () => {
  const css = readFileSync('src/core/look.css', 'utf8')
  for (const name of ['--button-from', '--button-to', '--button-over', '--color-yard-600']) expect(contrast(new RegExp(`${name}: (#[0-9a-f]{6})`).exec(css)![1]!, '#ffffff'), name).toBeGreaterThanOrEqual(4.5)
})

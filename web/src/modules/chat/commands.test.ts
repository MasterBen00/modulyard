import { expect, test } from 'vitest'
import { commandIn, fitting } from './commands'

test('a command is a slash and a word at the very start', () => {
  expect(commandIn('/stock blue shirt ')).toEqual({ word: 'stock', text: 'blue shirt' })
  expect(commandIn('/away')).toEqual({ word: 'away', text: '' })
  expect(commandIn('See /away')).toBeNull()
  expect(commandIn('/ stock')).toBeNull()
  expect(commandIn('/home/user')).toBeNull()
})

test('offers what fits while the word is typed', () => {
  const offers = [{ word: 'away' }, { word: 'find' }, { word: 'stock' }]
  expect(fitting(offers, '/')).toHaveLength(3)
  expect(fitting(offers, '/st')).toEqual([{ word: 'stock' }])
  expect(fitting(offers, '/stock ')).toEqual([])
  expect(fitting(offers, 'Hello')).toEqual([])
})

import { expect, test } from 'vitest'
import { fromToday, noSettings, tidy } from './automations'

test('keeps only what the action uses', () => {
  const all = { ...noSettings(), person: 'p', title: 'T', text: 'x', to: 'a@b.test', address: 'https://a.test', field: 'dueOn', value: '1', days: 3 }
  expect(tidy('TASK', all)).toEqual({ ...noSettings(), person: 'p', title: 'T', days: 3 })
  expect(tidy('EMAIL', all)).toEqual({ ...noSettings(), title: 'T', text: 'x', to: 'a@b.test' })
  expect(tidy('EMAIL', { ...all, toField: 'email' })).toEqual({ ...noSettings(), title: 'T', text: 'x', toField: 'email' })
  expect(tidy('FIELD', all)).toEqual({ ...noSettings(), field: 'dueOn', days: 3 })
  expect(tidy('FIELD', { ...all, days: null })).toEqual({ ...noSettings(), field: 'dueOn', value: '1' })
})

test('says how far a date is from today', () => {
  expect([-1, -3, 0, 1, 5].map(fromToday)).toEqual(['1 day ago', '3 days ago', 'today', 'in 1 day', 'in 5 days'])
})

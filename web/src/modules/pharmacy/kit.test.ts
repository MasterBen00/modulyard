import { describe, expect, it } from 'vitest'
import { age, short, typed } from './kit'

describe('pharmacy', () => {
  it('knows how old somebody is on a day', () => {
    expect(age('1980-05-17', '2026-05-16')).toBe(45)
    expect(age('1980-05-17', '2026-05-17')).toBe(46)
    expect(age('2024-02-29', '2025-02-28')).toBe(0)
  })
  it('adds up the same medicine before it looks at the shelf', () => {
    expect(short([{ medicine: 'a', quantity: '6', free: '10' }, { medicine: 'a', quantity: '6', free: '10' }, { medicine: 'b', quantity: '10', free: '10' }, { medicine: 'c', quantity: '5', free: null }])).toEqual(['a'])
  })
  it('reads numbers with a point or a comma', () => {
    expect(typed(' 4,5 ')).toBe(4.5)
    expect(typed('-2')).toBe(-2)
    expect(typed('')).toBeNull()
    expect(typed('4.5.1')).toBeNull()
  })
})

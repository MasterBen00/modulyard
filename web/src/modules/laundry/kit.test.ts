import { describe, expect, it } from 'vitest'
import { addDays, decimal, plural, rateName, tagLink, tags, words } from './kit'

describe('laundry screens', () => {
  it('accepts repeated and mixed-case scanner input once', () => {
    expect(tags(' ldy-1/2\nLDY-1/2 ldy-1/3  ')).toEqual(['LDY-1/2', 'LDY-1/3'])
    expect(tags(' ')).toEqual([])
    expect(tagLink('LDY-1/2')).toBe('/laundry/scan?tag=LDY-1%2F2')
  })
  it('keeps money and weight as decimal text', () => {
    expect(decimal(' 2,175 ')).toBe('2.175')
    expect(decimal('0')).toBe('0')
    expect(decimal('  ')).toBeNull()
  })
  it('uses calendar days across month and year changes', () => {
    expect(addDays('2028-02-28', 2)).toBe('2028-03-01')
    expect(addDays('2030-01-01', -1)).toBe('2029-12-31')
  })
  it('labels the price basis and counts correctly', () => {
    expect(rateName({ id: 'bag', name: 'Bag', service: 'WASH', unit: 'KG', price: '30.00' })).toBe('Bag · Wash · per kg')
    expect(plural(1, 'piece')).toBe('1 piece')
    expect(plural(2, 'piece')).toBe('2 pieces')
    expect(words('Folded, starch\n Hanger')).toEqual(['Folded', 'starch', 'Hanger'])
  })
})

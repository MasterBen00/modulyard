import { expect, test } from 'vitest'
import { clock, nameFrom, short, together, usedNames } from './payroll'

test('a title gives a name for formulas', () => {
  expect(nameFrom('House rent')).toBe('house_rent')
  expect(nameFrom('  2nd bonus (Eid) ')).toBe('nd_bonus_eid')
  expect(nameFrom('!!')).toBe('')
})

test('names are found in a formula, without its functions', () => {
  expect(usedNames('if(Monthly, min(basic, 5) / days, basic * 2)')).toEqual(['monthly', 'basic', 'days'])
})

test('the same warning names everybody at once, and what stops the run comes first', () => {
  const found = together([{ employeeId: 'a', level: 'LOOK', code: 'bank', text: 'No bank' }, { employeeId: 'b', level: 'LOOK', code: 'bank', text: 'No bank' }, { employeeId: null, level: 'STOP', code: 'nobody', text: 'Nobody' }], (id) => id.toUpperCase())
  expect(found.map((f) => [f.text, f.people.map((p) => p.name)])).toEqual([['Nobody', []], ['No bank', ['A', 'B']]])
})

test('long fractions are shown short', () => {
  expect(short('346.15384615384615')).toBe('346.1538')
  expect(short('2.5')).toBe('2.5')
  expect(clock('127.53333333')).toBe('127:32')
})

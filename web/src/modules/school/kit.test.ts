import { describe, expect, it } from 'vitest'
import { average, readMark, showMark, termOf, weekday, type Test } from './kit'

const test = (id: string, most: string, weight: string): Test => ({ id, name: id, kind: 'TEST', date: '2026-10-01', most, weight, published: false })

describe('marks', () => {
  it('reads numbers, missed tests and nothing', () => {
    expect(readMark(' 7,5 ', '10')).toEqual({ points: '7.5', missed: false })
    expect(readMark('X', '10')).toEqual({ points: null, missed: true })
    expect(readMark('', '10')).toEqual({ points: null, missed: false })
    for (const wrong of ['11', '-1', 'good', '1.234']) expect(readMark(wrong, '10')).toBeUndefined()
  })
  it('shows them the way they are typed', () => {
    expect(showMark({ exam: 'a', points: '7.50', missed: false, remark: null })).toBe('7.5')
    expect(showMark({ exam: 'a', points: null, missed: true, remark: null })).toBe('x')
    expect(showMark(undefined)).toBe('')
  })
  it('works out the average like the server', () => {
    const tests = [test('small', '20', '1'), test('big', '100', '3'), test('later', '10', '1')]
    expect(average(tests, { small: '20', big: '60' })).toBe(70)
    expect(average(tests, { small: '5', big: 'x' })).toBe(6.3)
    expect(average(tests, {})).toBeNull()
  })
})

describe('days', () => {
  const terms = [{ id: '1', name: 'One', firstDay: '2026-09-01', lastDay: '2026-12-10' }, { id: '2', name: 'Two', firstDay: '2027-01-05', lastDay: '2027-04-01' }]
  it('finds the term, also in the holidays', () => {
    expect(termOf(terms, '2026-10-01')?.name).toBe('One')
    expect(termOf(terms, '2026-12-25')?.name).toBe('One')
    expect(termOf(terms, '2027-05-01')?.name).toBe('Two')
    expect(termOf(terms, '2026-08-01')?.name).toBe('One')
    expect(termOf([], '2026-08-01')).toBeUndefined()
  })
  it('names the day of the week', () => { expect(weekday('2026-12-28')).toBe('MONDAY'); expect(weekday('2026-12-27')).toBe('SUNDAY') })
})

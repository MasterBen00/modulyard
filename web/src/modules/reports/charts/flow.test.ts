import { expect, test } from 'vitest'
import type { Result } from '../reports'
import { byCountry, flow, grid } from './flow'

const result = (columns: [string, string][], rows: unknown[][]) => ({ columns: columns.map(([title, kind]) => ({ title, kind })), rows: rows.map((values) => ({ values, look: 'NORMAL', indent: 0, link: null })), note: null, problem: null }) as unknown as Result
const two: [string, string][] = [['Town', 'TEXT'], ['Seller', 'TEXT'], ['Sales', 'MONEY']]

test('all that leaves the left arrives on the right', () => {
  const f = flow(result(two, [['Dhaka', 'Ann', '60'], ['Dhaka', 'Bo', '20'], ['Khulna', 'Ann', '20'], ['Khulna', 'Bo', '-5']]))
  expect(f.left.map((n) => [n.name, n.value])).toEqual([['Dhaka', 80], ['Khulna', 20]])
  expect(f.right.map((n) => [n.name, n.value])).toEqual([['Ann', 80], ['Bo', 20]])
  expect(f.bands).toHaveLength(3)
  expect(f.skipped).toBe(1)
  expect(f.left[0]!.height).toBeCloseTo(78.4)
})

test('small ones go together and names keep their distance', () => {
  const f = flow(result(two, Array.from({ length: 20 }, (_, i) => [`T${i}`, 'Ann', String(i ? 1 : 500)])))
  expect(f.left).toHaveLength(8)
  expect(f.left.at(-1)).toMatchObject({ name: 'All others', value: 13 })
  f.left.slice(1).forEach((n, i) => expect(n.label - f.left[i]!.label).toBeGreaterThanOrEqual(6.99))
  expect(f.left.at(-1)!.label).toBeLessThanOrEqual(100)
})

test('two groups become rows and columns', () => {
  const g = grid(result(two, [['Dhaka', 'Ann', '60'], ['Khulna', 'Bo', '30']]))
  expect(g.columns.map((c) => c.title)).toEqual(['Ann', 'Bo'])
  expect(g.rows[1]!.cells).toEqual([{ value: null, share: 0 }, { value: '30', share: 0.5 }])
})

test('countries are found by code and by name', () => {
  const m = byCountry(result([['Country', 'TEXT'], ['Sales', 'MONEY']], [['bd', '5'], ['Bangladesh', '6'], ['Côte d’Ivoire', '2'], ['Bosnia and Herzegovina', '3'], ['Mars', '4']]), ['BD', 'BA', 'CI'])
  expect(Object.fromEntries(m.values)).toEqual({ BD: 11, BA: 3, CI: 2 })
  expect(m.unknown).toBe(4)
})

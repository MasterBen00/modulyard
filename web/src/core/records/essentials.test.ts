import { expect, it } from 'vitest'
import { canWait } from './essentials'
import type { Row } from './layout'
import { plainTitles, type Field, type RecordType } from './types'

const field = (name: string, more: Partial<Field> = {}) => ({ name, title: name, kind: 'TEXT', required: false, lines: [], ...more }) as unknown as Field
const rows = (...fields: Field[]) => fields.map((f): Row => ({ key: f.name, field: f, wide: false }))
const eight = Array.from({ length: 8 }, (_, i) => field(`f${i}`))

it('lets only empty, optional fields wait', () => {
  const form = rows(...eight, field('must', { required: true }), field('lines', { kind: 'LINES' }), field('typed'), field('a'), field('b'), field('c'), field('d'))
  expect([...canWait(form, (f) => f === 'typed')]).toEqual(['a', 'b', 'c', 'd'])
})
it('shows a short form whole', () => expect(canWait(rows(...eight, field('a'), field('b'), field('c')), () => false).size).toBe(0))

it('takes the example out of a title', () => {
  const [type] = plainTitles([{ fields: [field('t', { title: 'Not before, such as 09:00' }), field('k', { title: 'Kind, such as big', kind: 'CHOICE' }), field('l', { kind: 'LINES', lines: [field('x', { title: 'Size, such as: M' })] })] } as unknown as RecordType])
  expect(type!.fields.map((f) => [f.title, f.example])).toEqual([['Not before', '09:00'], ['Kind, such as big', undefined], ['l', undefined]])
  expect(type!.fields[2]!.lines[0]).toMatchObject({ title: 'Size', example: 'M' })
})

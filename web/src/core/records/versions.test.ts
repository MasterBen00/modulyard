import { expect, test } from 'vitest'
import type { Field, RecordType } from './types'
import { differences } from './versions'

const field = (name: string, kind: Field['kind'], more: Partial<Field> = {}) => ({ name, title: name, kind, readOnly: false, choices: [], lines: [], ...more }) as unknown as Field
const type = { fields: [field('note', 'TEXT'), field('state', 'TEXT'), field('lines', 'LINES', { lines: [field('text', 'TEXT'), field('received', 'TEXT', { readOnly: true })] })] } as RecordType

test('a moved line is not a change, but a changed, new or removed one is', () => {
  const before = { labels: {}, values: { note: 'a', state: 'DRAFT', lines: [{ id: 1, text: 'one' }, { id: 2, text: 'two' }, { id: 3, text: 'three' }] } }
  const now = { labels: {}, values: { note: 'a', state: 'ORDERED', lines: [{ id: 2, text: 'two', received: '5' }, { id: 1, text: 'ONE' }, { id: 4, text: 'four' }] } }
  expect(differences(type, before, before)).toEqual([])
  expect(differences(type, before, now)).toEqual([
    { field: 'lines, line 2', before: 'text: one', now: 'text: ONE' }, { field: 'lines, line 3', before: 'text: three', now: '' }, { field: 'lines, line 3', before: '', now: 'text: four' },
  ])
})

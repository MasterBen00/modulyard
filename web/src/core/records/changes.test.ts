import { beforeEach, expect, test } from 'vitest'
import { me, type Me } from '../session'
import { changeText } from './changes'
import { plainTitles, type Field, type RecordType } from './types'

beforeEach(() => {
  me.value = { company: { currencyCode: 'GBP', numberFormat: 'standard', dateFormat: 'd MMM yyyy', timeZone: 'Asia/Dhaka' } } as Me
})
const field = (kind: Field['kind'], more: Partial<Field> = {}) => ({ name: 'a', title: 'A', kind, choices: [], lines: [], ...more }) as unknown as Field
const text = (f: Field, value: unknown) => changeText([f], 'A', value)

test('times, days, numbers and choices read as on the rest of the page', () => {
  expect(text(field('MOMENT'), '2027-01-01T16:39:32.459597Z')).toBe('1 Jan 2027, 22:39')
  expect(text(field('MOMENT'), '2027-01-01T16:39Z')).toBe('1 Jan 2027, 22:39')
  expect(text(field('DATE'), '2027-01-31')).toBe('31 Jan 2027')
  expect(text(field('MONEY'), '12345.675')).toBe('12,345.675')
  expect(text(field('YES_NO'), 'true')).toBe('Yes')
  expect(text(field('CHOICE', { choices: [{ value: 'OUT', title: 'On the way' }] }), 'OUT')).toBe('On the way')
})
test('what is hidden, empty, gone or typed by a person stays as it is', () => {
  for (const kind of ['MOMENT', 'DATE', 'MONEY', 'YES_NO', 'CHOICE', 'TEXT'] as const) expect(text(field(kind), 'hidden')).toBe('hidden')
  expect(text(field('DATE'), null)).toBe('empty')
  expect(text(field('CHOICE'), 'OLD')).toBe('OLD')
  expect(text(field('TEXT'), '2027-01-31')).toBe('2027-01-31')
  expect(changeText([], 'A', '2027-01-01T16:39:32Z')).toBe('1 Jan 2027, 22:39')
  expect(changeText([], 'A', '3 lines')).toBe('3 lines')
})
test('a field is found by its title, also with an example in it or when two have the same', () => {
  const [type] = plainTitles([{ fields: [field('DECIMAL', { title: 'Hours, such as 1.5' }), field('DATE', { title: 'Not' })] } as unknown as RecordType])
  expect(changeText(type!.fields, 'Hours, such as 1.5', '1234.5')).toBe('1,234.5')
  const added = [field('CHOICE', { choices: [{ value: 'BY_US', title: 'By us' }] }), field('MOMENT')]
  expect(changeText(added, 'A', 'BY_US')).toBe('By us')
  expect(changeText(added, 'A', '2027-01-01T16:39:32Z')).toBe('1 Jan 2027, 22:39')
  expect(changeText(added, 'A', null)).toBe('empty')
})

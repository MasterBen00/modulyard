import { expect, test } from 'vitest'
import { missing, overlay, right, type Unsent } from './answers'
import type { Inspection, Question } from './kit'

const question = (more: Partial<Question> = {}): Question => ({ id: 'q', section: null, text: 'Exit is free', kind: 'CHECK', unit: null, lowest: null, highest: null, critical: false, photo: false, answer: null, number: null, note: null, at: null, photos: [], ...more })
const inspection = (questions: Question[]): Inspection => ({ id: 'i', number: 'INS-1', name: 'Walk', place: null, dueOn: '2026-12-24', state: 'OPEN', assignee: null, instructions: null, questions })

test('a number is right within its limits, the limits included', () => {
  const limits = { lowest: '10', highest: '15' }
  expect(['9.9', '10', '15', '15.1', '', null].map((n) => right(limits, n))).toEqual(['BAD', 'GOOD', 'GOOD', 'BAD', null, null])
  expect(right({ lowest: null, highest: '4' }, '-20')).toBe('GOOD')
})

test('says what is missing before it can be finished', () => {
  expect(missing(question())).toBe('Answer this')
  expect(missing(question({ answer: 'GOOD', photo: true }))).toBe('Add a photo')
  expect(missing(question({ answer: 'BAD', critical: true }))).toBe('Write down what is wrong')
  expect(missing(question({ answer: 'SKIP', photo: true, critical: true }))).toBeNull()
  expect(missing(question({ kind: 'TEXT' }))).toBe('Answer this')
})

test('what waits on the phone is shown as given, the newest last, and finished work leaves the list', () => {
  const wait = (work: Unsent['work']): Unsent => ({ title: '', inspection: 'i', problem: null, work })
  const answer = (n: string) => wait({ kind: 'ANSWER', answer: { id: 'q', answer: null, number: n, note: null, at: '2026-12-24T10:00:00Z' } })
  const photo = wait({ kind: 'PHOTO', photo: { key: 'p', answerId: 'q', at: '', content: '' } })
  const all = [inspection([question({ kind: 'NUMBER', lowest: '10' })])]
  expect(overlay(all, [answer('12'), answer('8'), photo, photo])[0]!.questions[0]).toMatchObject({ number: '8', answer: 'BAD', photos: ['p'] })
  expect(all[0]!.questions[0]!.number).toBeNull()
  expect(overlay(all, [wait({ kind: 'FINISH', note: null })])).toEqual([])
})

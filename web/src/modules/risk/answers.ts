import type { Inspection, Question } from './kit'

export interface Given { id: string; answer: Question['answer']; number: string | null; note: string | null; at: string }
export type Work = { kind: 'ANSWER'; answer: Given } | { kind: 'PHOTO'; photo: { key: string; answerId: string; at: string; content: string } } | { kind: 'FINISH'; note: string | null }
/** @param at its place in the queue */
export interface Unsent { at?: number; title: string; inspection: string; work: Work; problem: string | null }

/** The same rule as on the server: whether a number is right follows from the limits. */
export function right(q: Pick<Question, 'lowest' | 'highest'>, number: string | null): 'GOOD' | 'BAD' | null {
  if (number === null || !number.trim() || Number.isNaN(Number(number))) return null
  return (q.lowest !== null && Number(number) < Number(q.lowest)) || (q.highest !== null && Number(number) > Number(q.highest)) ? 'BAD' : 'GOOD'
}

/** What is missing before it can be finished, or null. */
export function missing(q: Question): string | null {
  if (q.answer === 'SKIP') return null
  if (q.kind === 'TEXT' ? !q.note : !q.answer) return 'Answer this'
  if (q.photo && !q.photos.length) return 'Add a photo'
  return q.critical && q.answer === 'BAD' && !q.note ? 'Write down what is wrong' : null
}

/** What the server knows, together with what still waits on this phone. Finished inspections leave the list. */
export function overlay(all: Inspection[], waiting: Unsent[]): Inspection[] {
  const done = new Set(waiting.filter((u) => u.work.kind === 'FINISH').map((u) => u.inspection))
  return all.filter((i) => !done.has(i.id)).map((i) => {
    const mine = waiting.filter((u) => u.inspection === i.id)
    if (!mine.length) return i
    return { ...i, questions: i.questions.map((q) => {
      let next = q
      for (const { work } of mine) {
        if (work.kind === 'ANSWER' && work.answer.id === q.id) next = { ...next, note: work.answer.note, number: work.answer.answer === 'SKIP' ? null : work.answer.number, at: work.answer.at, answer: q.kind === 'NUMBER' && work.answer.answer !== 'SKIP' ? right(q, work.answer.number) : work.answer.answer }
        else if (work.kind === 'PHOTO' && work.photo.answerId === q.id && !next.photos.includes(work.photo.key)) next = { ...next, photos: [...next.photos, work.photo.key] }
      }
      return next
    }) }
  })
}

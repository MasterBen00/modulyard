import { expect, test } from 'vitest'
import { apply, closed, pictures, type KeptCourse, type KeptLesson } from './phone'

const lesson = (key: string, more: Partial<KeptLesson> = {}): KeptLesson => ({ key, kind: 'PAGE', title: key, required: true, minutes: null, done: false, blocks: [], ...more })
const course = (inOrder: boolean, ...lessons: KeptLesson[]): KeptCourse => ({ id: 'c', name: 'C', due: null, inOrder, lessons })
const why = (c: KeptCourse, i: number) => closed(c, c.lessons[i]!)

test('reading one page opens the next in a course with an order', () => {
  const before = course(true, lesson('a'), lesson('b'))
  expect(why(before, 1)).toBe('Finish “a” first')
  expect(why(apply({ courses: [before] }, 'c', { lesson: 'a' }).courses[0]!, 1)).toBeNull()
  expect(before.lessons[0]!.done).toBe(false)
  expect(why(course(false, lesson('a'), lesson('b')), 1)).toBeNull()
})

test('a quiz and a page without its words need a connection', () => {
  expect(why(course(false, lesson('q', { kind: 'QUIZ', blocks: null })), 0)).toBe('Needs a connection')
  expect(why(course(false, lesson('p', { blocks: null })), 0)).toBe('Needs a connection')
})

test('only pictures are kept', () => {
  const blocks = [{ type: 'PICTURE' as const, file: 'x' }, { type: 'VIDEO' as const, file: 'y' }, { type: 'TEXT' as const, text: 'z' }]
  expect(pictures({ courses: [course(false, lesson('a', { blocks }))] })).toEqual(['/api/m/learning/my/c/files/x'])
})

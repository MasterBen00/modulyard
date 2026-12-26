import { offlineWork } from '../../core/offlineWork'
import { me } from '../../core/session'
import type { Block, Kind } from './types'

export interface KeptLesson { key: string; kind: Kind; title: string; required: boolean; minutes: number | null; done: boolean; blocks: Block[] | null }
export interface KeptCourse { id: string; name: string; due: string | null; inOrder: boolean; lessons: KeptLesson[] }
export interface Phone { courses: KeptCourse[] }
export interface Job { lesson: string }

export const apply = (known: Phone, id: string, job: Job): Phone => ({ courses: known.courses.map((c) => (c.id === id ? { ...c, lessons: c.lessons.map((l) => (l.key === job.lesson ? { ...l, done: true } : l)) } : c)) })

/** @returns why a lesson cannot be read here now, or null when it can */
export function closed(course: KeptCourse, lesson: KeptLesson): string | null {
  if (lesson.kind !== 'PAGE') return 'Needs a connection'
  const before = course.inOrder && !lesson.done ? course.lessons.slice(0, course.lessons.indexOf(lesson)).find((l) => l.required && !l.done) : undefined
  if (before) return `Finish “${before.title}” first`
  return lesson.blocks ? null : 'Needs a connection'
}

export const pictures = (known: Phone) => known.courses.flatMap((c) => c.lessons.flatMap((l) => (l.blocks ?? []).filter((b) => b.type === 'PICTURE' && b.file).map((b) => `/api/m/learning/my/${c.id}/files/${b.file}`)))

const shelf = () => caches.open(`learning-pictures-${me.value!.companyId}-${me.value!.userId}`)

/** Keeps the pictures of the lessons too, and lets go of those nobody needs any more. */
export async function keepPictures(known: Phone) {
  if (!('caches' in window)) return
  const wanted = new Set(pictures(known)), cache = await shelf()
  for (const have of await cache.keys()) {
    const path = new URL(have.url).pathname
    if (!wanted.delete(path)) await cache.delete(have)
  }
  for (const path of wanted) {
    const answer = await fetch(path)
    if (answer.ok) await cache.put(path, answer)
  }
}
export async function picture(path: string): Promise<string> {
  const kept = 'caches' in window ? await (await shelf()).match(path) : undefined
  return kept ? URL.createObjectURL(await kept.blob()) : path
}

export const lessons = () => offlineWork<Phone, Job>({
  page: '/learning/offline',
  load: '/api/m/learning/my/offline',
  apply,
  send: (id, job, ask) => ask('POST', `/api/m/learning/my/${id}/lessons/${job.lesson}/done`),
})

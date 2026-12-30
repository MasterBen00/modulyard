export interface Warning { text: string; stop: boolean }
export interface Subscription { id: string; plan: string; state: string; until: string | null; ends: boolean; unpaid: boolean }
export interface Goal { id: string; name: string; kind: string; first: string | null; target: string | null; now: string | null; until: string | null; state: string }
export interface Body { date: string; weight: string | null; fat: string | null; muscle: string | null; waist: string | null }
export interface Lift { exercise: string; name: string; weight: string; reps: number; once: string; date: string }
export interface Muscle { muscle: string; sets: number }
export interface Used { exercise: string; name: string; kind: string; times: number; last: string }
export interface Point { date: string; weight: string | null; reps: number | null; once: string | null; seconds: number | null; distance: string | null; volume: string }
export interface Done { weight: string | null; reps: number | null; seconds: number | null; distance: string | null }
export interface Task {
  exercise: string; name: string; kind: string; muscle: string; photo: string | null; video: string | null; about: string | null; mistakes: string | null; instead: string | null; sets: number; reps: string | null; rest: number | null; note: string | null
  weight: string | null; why: string | null; last: Done[]; lastOn: string | null; best: string | null
}
export interface Session { plan: string; name: string; about: string | null; endsOn: string; week: number; weeks: number; days: string[]; next: string; day: string; tasks: Task[] }
export interface Question { question: string; stop: boolean }
export interface Choice { id: string; name: string; kind: string }
/** One set as somebody types it. Everything is text until it is sent. */
export interface Row { weight: string; reps: string; seconds: string; distance: string; warmUp: boolean; done: boolean }
export interface Block { exercise: string; name: string; kind: string; task: Task | null; rows: Row[] }

export const MUSCLES: Record<string, string> = { LEGS: 'Legs', CHEST: 'Chest', BACK: 'Back', SHOULDERS: 'Shoulders', ARMS: 'Arms', CORE: 'Core', WHOLE: 'Whole body', HEART: 'Heart and lungs' }
export const FEELINGS: [string, string][] = [['1', 'Very hard'], ['2', 'Hard'], ['3', 'Right'], ['4', 'Good'], ['5', 'Easy']]
export const STATES: Record<string, string> = { ACTIVE: 'Running', TRIAL: 'Free trial', PAUSED: 'Paused', ENDED: 'Ended', DRAFT: 'Not started', PLANNED: 'Starts later', NONE: 'No membership' }
export const COUNTS: Record<string, string> = { VISITS: 'days', WORKOUTS: 'workouts', VOLUME: 'moved', DISTANCE: 'km', MINUTES: 'minutes' }
export const many = (n: number, one: string, more = `${one}s`) => `${n} ${n === 1 ? one : more}`
export const plain = (n: string | number | null | undefined) => (n === null || n === undefined || n === '' ? '' : String(Number(n)))

/** 95 seconds is 1:35. */
export const clock = (seconds: number) => `${Math.floor(seconds / 60)}:${String(Math.round(seconds % 60)).padStart(2, '0')}`
/** Seconds from "90", "1:30" or "1:02:03". Undefined when it is none of these. */
export function readTime(typed: string): number | null | undefined {
  const text = typed.trim()
  if (!text) return null
  if (!/^\d{1,5}(:\d{1,2}){0,2}$/.test(text)) return undefined
  return text.split(':').reduce((sum, part) => sum * 60 + Number(part), 0)
}
export function readNumber(typed: string): string | null | undefined {
  const text = typed.trim().replace(',', '.')
  if (!text) return null
  return /^\d{1,6}(\.\d{1,3})?$/.test(text) ? text : undefined
}

export function setText(s: Done, unit: string): string {
  const parts = []
  if (s.weight !== null && Number(s.weight) > 0) parts.push(`${plain(s.weight)} ${unit}`)
  if (s.reps !== null) parts.push(parts.length ? `x ${s.reps}` : `${s.reps} times`)
  if (s.distance !== null) parts.push(`${plain(s.distance)} km`)
  if (s.seconds !== null) parts.push(parts.length ? `in ${clock(s.seconds)}` : clock(s.seconds))
  return parts.join(' ')
}

const empty = (): Row => ({ weight: '', reps: '', seconds: '', distance: '', warmUp: false, done: false })
/** The rows somebody sees when a workout begins: the weight we suggest, and room for what they do. */
export function blockOf(task: Task): Block {
  return { exercise: task.exercise, name: task.name, kind: task.kind, task, rows: Array.from({ length: task.sets }, () => ({ ...empty(), weight: task.kind === 'WEIGHT' ? plain(task.weight) : '' })) }
}
export const another = (block: Block): Row => { const last = block.rows.at(-1); return { ...empty(), weight: last?.weight ?? '', reps: last?.reps ?? '' } }
export const freeBlock = (c: Choice): Block => ({ exercise: c.id, name: c.name, kind: c.kind, task: null, rows: [empty()] })

/** What counts for a kind of exercise. A row without it was not done. */
const filled = (kind: string, r: Row) => (kind === 'WEIGHT' || kind === 'BODY' ? r.reps : kind === 'TIME' ? r.seconds : r.seconds || r.distance).trim() !== ''
/** What is sent, or the first thing that is not right. Rows that were left empty are left out. */
export function setsOf(blocks: Block[]): { sets: object[] } | { problem: string } {
  const sets = []
  for (const b of blocks) {
    for (const r of b.rows) {
      if (!filled(b.kind, r)) continue
      const reps = r.reps.trim()
      const weight = readNumber(r.weight)
      const seconds = readTime(r.seconds)
      const distance = readNumber(r.distance)
      if ((reps && !/^\d{1,5}$/.test(reps)) || weight === undefined || seconds === undefined || distance === undefined) return { problem: `Look at the numbers of ${b.name}.` }
      sets.push({ exercise: b.exercise, weight, reps: reps ? Number(reps) : null, seconds, distance, warmUp: r.warmUp })
    }
  }
  return sets.length ? { sets } : { problem: 'Write down at least one set.' }
}
/** How far a goal is, in percent, whether the number should go up or down. */
export function reached(g: Goal): number | null {
  if (g.state === 'REACHED') return 100
  if (g.first === null || g.target === null || g.now === null) return null
  const way = Number(g.target) - Number(g.first)
  return way === 0 ? 100 : Math.max(0, Math.min(100, Math.round(((Number(g.now) - Number(g.first)) / way) * 100)))
}
/** The last weeks as rows of Monday to Sunday, the oldest first. */
export function weeksOf(days: string[], today: string, weeks = 12): { date: string; here: boolean; later: boolean }[][] {
  const here = new Set(days)
  const now = new Date(`${today}T12:00:00Z`)
  const monday = new Date(now)
  monday.setUTCDate(now.getUTCDate() - ((now.getUTCDay() + 6) % 7) - (weeks - 1) * 7)
  return Array.from({ length: weeks }, (_, w) => Array.from({ length: 7 }, (_, d) => {
    const day = new Date(monday)
    day.setUTCDate(monday.getUTCDate() + w * 7 + d)
    const date = day.toISOString().slice(0, 10)
    return { date, here: here.has(date), later: date > today }
  }))
}

export interface Term { id: string; name: string; firstDay: string; lastDay: string }
export interface Year { id: string; name: string; firstDay: string; lastDay: string; now: boolean; terms: Term[] }
export interface Klass { id: string; name: string; level: string; teacher: string | null; room: string | null; students: number; seats: number | null; marked: number; missing: number; late: number; mine: boolean }
export interface Course { id: string; subject: string; code: string | null; colour: string | null; teacher: string | null; teacherName: string | null; lessons: number; placed: number; room: string | null; split: boolean; mine: boolean }
export interface Period { id: string; name: string; starts: string; ends: string; lesson: boolean }
export interface Lesson { slot: string; day: string; period: string; course: string; klass: string; className: string; subject: string; code: string | null; colour: string | null; teacher: string | null; teacherName: string | null; room: string | null; split: boolean }
export interface TodayLesson { lesson: Lesson; starts: string; ends: string; away: boolean; cover: string | null; coverName: string | null; cancelled: boolean; note: string | null }
export interface Test { id: string; name: string; kind: string; date: string; most: string; weight: string; published: boolean }
export interface Given { exam: string; points: string | null; missed: boolean; remark: string | null }

export const DAYS = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY']
export const dayName = (day: string) => day.charAt(0) + day.slice(1).toLowerCase()
export const weekday = (date: string) => DAYS[(new Date(`${date}T12:00:00Z`).getUTCDay() + 6) % 7]!
export const STATES: Record<string, string> = { HERE: 'Here', LATE: 'Late', ABSENT: 'Absent', EXCUSED: 'Excused' }
export const REASONS: Record<string, string> = { ILL: 'Ill', DOCTOR: 'Doctor', FAMILY: 'Family', TRIP: 'Trip or holiday', OTHER: 'Something else' }
export const KINDS: Record<string, string> = { TEST: 'Test', EXAM: 'Exam', HOMEWORK: 'Homework', PROJECT: 'Project', ORAL: 'Oral' }
/** Soft colours of subjects; the name always stands on them, so nobody needs to tell colours apart. */
export const COLOURS: Record<string, string> = {
  BLUE: 'border-l-blue-500 bg-blue-500/10', GREEN: 'border-l-green-500 bg-green-500/10', AMBER: 'border-l-amber-500 bg-amber-500/10', RED: 'border-l-red-500 bg-red-500/10', VIOLET: 'border-l-violet-500 bg-violet-500/10',
  TEAL: 'border-l-teal-500 bg-teal-500/10', PINK: 'border-l-pink-500 bg-pink-500/10', GREY: 'border-l-slate-500 bg-slate-500/10',
}
export const colour = (name: string | null) => COLOURS[name ?? 'GREY'] ?? COLOURS.GREY!

export function plus(day: string, days: number): string { const d = new Date(`${day}T12:00:00Z`); d.setUTCDate(d.getUTCDate() + days); return d.toISOString().slice(0, 10) }
export const many = (n: number, one: string, more = `${one}s`) => `${n} ${n === 1 ? one : more}`

/** What somebody typed into the box of a mark: a number, "x" for a missed test, or nothing. Undefined when it is none of these or more than the full marks. */
export function readMark(typed: string, most: string): { points: string | null; missed: boolean } | undefined {
  const text = typed.trim().replace(',', '.')
  if (!text) return { points: null, missed: false }
  if (/^x$/i.test(text)) return { points: null, missed: true }
  return /^\d{1,5}(\.\d{1,2})?$/.test(text) && Number(text) <= Number(most) ? { points: text, missed: false } : undefined
}
export const showMark = (m: Given | undefined) => (!m ? '' : m.missed ? 'x' : m.points === null ? '' : String(Number(m.points)))

/** The same average as the server gives: every test in percent by its weight, a missed one is zero, one without a mark does not count. */
export function average(tests: Test[], marks: Record<string, string>): number | null {
  let sum = 0
  let weight = 0
  for (const t of tests) {
    const m = readMark(marks[t.id] ?? '', t.most)
    if (!m || (m.points === null && !m.missed)) continue
    sum += (Number(m.points ?? 0) / Number(t.most)) * 100 * Number(t.weight)
    weight += Number(t.weight)
  }
  return weight ? Math.round((sum / weight) * 10) / 10 : null
}
/** The term of a day, or the last one that began, or the first. */
export const termOf = (terms: Term[], day: string) => terms.find((t) => t.firstDay <= day && t.lastDay >= day) ?? [...terms].reverse().find((t) => t.firstDay <= day) ?? terms[0]

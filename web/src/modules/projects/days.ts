/** Days are year-month-day text, so no time zone can shift them. */
export function addDays(day: string, days: number): string {
  const date = new Date(`${day}T00:00:00Z`)
  date.setUTCDate(date.getUTCDate() + days)
  return date.toISOString().slice(0, 10)
}

export const daysBetween = (from: string, to: string) => Math.round((Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / 86_400_000)

export const mondayOf = (day: string) => addDays(day, -((new Date(`${day}T00:00:00Z`).getUTCDay() + 6) % 7))

export const shortDay = (day: string, options: Intl.DateTimeFormatOptions = { day: 'numeric', month: 'short' }) => new Intl.DateTimeFormat('en-GB', { ...options, timeZone: 'UTC' }).format(new Date(`${day}T00:00:00Z`))

/** People type 1:30, 1,5 or 1.5 for the same thing. Empty is no time at all. @returns null when it is not a time */
export function readHours(text: string): string | null {
  const typed = text.trim().replace(',', '.')
  if (!typed) return '0'
  const clock = /^(\d{1,2}):([0-5]\d)$/.exec(typed)
  if (clock) return String(Math.round((Number(clock[1]) + Number(clock[2]) / 60) * 100) / 100)
  return /^\d{1,2}(\.\d{1,2})?$|^\.\d{1,2}$/.test(typed) ? String(Number(typed)) : null
}

export function clock(seconds: number): string {
  const part = (n: number) => String(Math.floor(n)).padStart(2, '0')
  return `${part(seconds / 3600)}:${part((seconds / 60) % 60)}:${part(seconds % 60)}`
}

export interface Task { id: string; partOf: string | null; startsOn: string | null; dueOn: string | null }

/** Puts each part under its whole, and says how deep it is. A part whose whole is not in the list stands on its own. */
export function asTree<T extends Task>(tasks: T[]): (T & { depth: number })[] {
  const ids = new Set(tasks.map((t) => t.id))
  const from = (t: T) => t.startsOn ?? t.dueOn ?? '9999'
  const sorted = [...tasks].sort((a, b) => from(a).localeCompare(from(b)) || (a.dueOn ?? '9999').localeCompare(b.dueOn ?? '9999'))
  const under = (whole: string | null, depth: number): (T & { depth: number })[] =>
    sorted.filter((t) => (whole === null ? !t.partOf || !ids.has(t.partOf) : t.partOf === whole)).flatMap((t) => [{ ...t, depth }, ...under(t.id, depth + 1)])
  return under(null, 0)
}

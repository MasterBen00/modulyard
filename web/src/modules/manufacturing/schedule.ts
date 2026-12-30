const DAY = 86_400_000
const number = (day: string) => Date.parse(`${day}T00:00:00Z`) / DAY

/** Days in a row, with the number of the weekday: 1 is Monday, 7 is Sunday. */
export function daysFrom(first: string, many: number) {
  return Array.from({ length: many }, (_, i) => {
    const d = new Date((number(first) + i) * DAY)
    return { day: d.toISOString().slice(0, 10), week: d.getUTCDay() || 7 }
  })
}

/** Where a bar stands on a line of days, or null when it is outside. Both days count. */
export function span(from: string, to: string, first: string, many: number) {
  const a = Math.max(number(from) - number(first), 0)
  const b = Math.min(number(to) - number(first) + 1, many)
  return b <= 0 || a >= many ? undefined : { left: `${(a / many) * 100}%`, width: `${((b - a) / many) * 100}%` }
}

export interface Maintenance { id: string; name: string; from: string; to: string; hoursPerDay: string | null }
export function remainingHours(centre: { hours: string; maintenance?: Maintenance[] }, day: string) {
  const hours = Number(centre.hours)
  const lost = (centre.maintenance ?? []).filter((window) => window.from <= day && day <= window.to)
    .reduce((sum, window) => sum + (window.hoursPerDay === null ? hours : Number(window.hoursPerDay)), 0)
  return Math.max(0, hours - lost)
}

/** How full a work centre is on one day, from 0 to 1. */
export function share(centre: { hours: string; load: { day: string; minutes: string }[]; maintenance?: Maintenance[] }, day: string) {
  const minutes = Number(centre.load.find((l) => l.day === day)?.minutes ?? 0)
  const hours = remainingHours(centre, day)
  return hours ? Math.min(minutes / (hours * 60), 1) : 0
}

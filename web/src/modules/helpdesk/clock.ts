export interface Clock {
  kind: 'FIRST_REPLY' | 'SOLUTION'; plan: string; zone: string; targetMinutes: number; usedMinutes: number; leftMinutes: number; startedAt: string; dueAt: string; paused: boolean; stoppedAt: string | null; met: boolean | null
  hours: { day: string; from: string; to: string }[]
  parts: { from: string; to: string | null; counted: number; reason: string | null }[]
}

const some = (n: number, word: string) => `${n} ${word}${n === 1 ? '' : 's'}`

/** Working time in words. It never says days, because a working day is not 24 hours. */
export function inWords(minutes: number): string {
  const all = Math.abs(Math.trunc(minutes))
  const hours = Math.floor(all / 60)
  const rest = all % 60
  if (!hours) return some(rest, 'minute')
  // Minutes do not matter when there are many hours.
  return !rest || hours >= 10 ? some(hours, 'hour') : `${some(hours, 'hour')} ${some(rest, 'minute')}`
}

export function status(clock: Clock): { text: string; look: 'good' | 'bad' | 'soon' | 'plain' } {
  const used = inWords(clock.usedMinutes)
  if (clock.stoppedAt) return clock.met === null ? { text: 'Stopped without a result', look: 'plain' } : clock.met ? { text: `Kept, in ${used}`, look: 'good' } : { text: `Missed, took ${used}`, look: 'bad' }
  if (clock.leftMinutes < 0) return { text: `Late by ${inWords(clock.leftMinutes)}`, look: 'bad' }
  if (clock.paused) return { text: `Paused, ${inWords(clock.leftMinutes)} left`, look: 'plain' }
  return { text: `Due in ${inWords(clock.leftMinutes)}`, look: clock.leftMinutes * 4 <= clock.targetMinutes ? 'soon' : 'plain' }
}

/** A moment on the clock of the place where the hours count, which may not be the reader's. */
export function there(value: string | null, zone: string): string {
  if (!value) return 'now'
  return new Intl.DateTimeFormat('en-GB', { timeZone: zone, weekday: 'short', day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(new Date(value))
}

const day = (key: string) => key.slice(0, 1) + key.slice(1, 3).toLowerCase()

/** Days with the same hours together: "Mon, Tue 09:00 to 17:00". */
export function week(hours: Clock['hours']): string[] {
  const days = new Map<string, string[]>()
  for (const h of hours) days.set(h.day, [...(days.get(h.day) ?? []), `${h.from} to ${h.to}`])
  const same = new Map<string, string[]>()
  for (const [key, times] of days) same.set(times.join(', '), [...(same.get(times.join(', ')) ?? []), day(key)])
  return [...same].map(([times, names]) => `${names.join(', ')}: ${times}`)
}

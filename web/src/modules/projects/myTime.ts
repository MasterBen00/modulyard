import { offlineWork } from '../../core/offlineWork'

export interface Entry { key: string; date: string; projectId: string; taskId: string | null; hours: string; note: string | null; state: string }
export interface Phone { company: string; today: string; projects: { id: string; name: string; tasks: { id: string; name: string }[] }[]; entries: Entry[] }

export const apply = (known: Phone, _: string, job: Entry): Phone => (known.entries.some((e) => e.key === job.key) ? known : { ...known, entries: [job, ...known.entries].sort((a, b) => b.date.localeCompare(a.date)) })

/** Quarters of an hour, and never nothing: whoever pressed Start did something. */
export const quarters = (from: number, to: number) => String(Math.min(24, Math.max(0.25, Math.round((to - from) / 900_000) / 4)))

/** "1:30", "1.5" and "1,5" are all one and a half hours. @returns null when it is not a time */
export function hoursOf(text: string): string | null {
  const clock = /^(\d{1,2}):([0-5]\d)$/.exec(text.trim())
  const n = clock ? Number(clock[1]) + Number(clock[2]) / 60 : /^\d{1,2}([.,]\d+)?$/.test(text.trim()) ? Number(text.trim().replace(',', '.')) : NaN
  return n > 0 && n <= 24 ? String(Math.round(n * 100) / 100) : null
}

export const myTime = () => offlineWork<Phone, Entry>({ page: '/my-time', load: '/api/projects/phone', apply, send: (_, entry, ask) => ask('POST', '/api/projects/phone', entry) })

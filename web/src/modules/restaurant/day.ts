/** What the picture of the day works out by itself. */
export interface Party { id: string; number: string; guest: string; important: boolean; phone: string | null; people: number; state: string; channel: string; occasion: string | null; allergies: string | null; wishes: string | null; note: string | null; from: string; to: string; seatedAt: string | null; tables: string[]; visits: number; missed: number; late: boolean; deposit: string | null; paid: string; event: string | null }
export interface Waiting { id: string; name: string; phone: string | null; people: number; quoted: number | null; area: string | null; note: string | null; state: string; cameAt: string; calledAt: string | null }
export interface Spot { id: string; name: string; area: string | null; seats: number; walkIns: boolean; about: string | null; order: boolean }
export interface Day {
  date: string; timeZone: string; starts: string; ends: string; canEdit: boolean; canAdd: boolean
  services: { id: string; name: string; from: string; to: string; goal: number | null; booked: number; came: number }[]
  tables: Spot[]; parties: Party[]; waiting: Waiting[]; events: { id: string; name: string; from: string; people: number; kind: string }[]
}
export const HERE = ['BOOKED', 'CONFIRMED', 'SEATED', 'DONE']
export const COMING = ['BOOKED', 'CONFIRMED']
const ms = (s: string) => new Date(s).getTime()

/** Where a party stands between the start and the end of the picture, in percent. */
export function place(from: string, to: string, starts: string, ends: string) {
  const all = ms(ends) - ms(starts)
  const left = Math.min(Math.max((ms(from) - ms(starts)) / all, 0), 1)
  const right = Math.min(Math.max((ms(to) - ms(starts)) / all, 0), 1)
  return { left: `${(left * 100).toFixed(3)}%`, width: `${(Math.max(right - left, 0) * 100).toFixed(3)}%` }
}
/** The whole hours of the picture. */
export function hours(starts: string, ends: string): string[] {
  const all: string[] = []
  for (let t = ms(starts); t < ms(ends) && all.length < 48; t += 3_600_000) all.push(new Date(t).toISOString())
  return all
}
/** Tables grouped by room, in the order they came. */
export function rooms(tables: Spot[]): { name: string; tables: Spot[] }[] {
  const all = new Map<string, Spot[]>()
  for (const t of tables) all.set(t.area ?? '', [...(all.get(t.area ?? '') ?? []), t])
  return [...all].map(([name, list]) => ({ name, tables: list }))
}
export const minutesSince = (from: string, now: number) => Math.max(0, Math.floor((now - ms(from)) / 60_000))
/** Free for a party that sits down now: nobody is there, and nobody comes within the minutes. */
export function freeNow(day: Day, now: number, minutes = 60): Spot[] {
  return day.tables.filter((t) => !t.order && !day.parties.some((p) => p.tables.includes(t.id) && (p.state === 'SEATED' || (COMING.includes(p.state) && ms(p.from) < now + minutes * 60_000))))
}

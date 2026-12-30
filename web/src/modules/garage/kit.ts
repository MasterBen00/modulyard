export interface Named { id: string; name: string }
export interface Slot { id: string; bay: string; job: string; number: string; car: string; contact: string; problem: string; state: string; startsAt: string; endsAt: string; person: string | null; personName: string | null; waits: boolean; note: string | null; online: boolean }
export interface Waiting { job: string; number: string; car: string; contact: string; problem: string; state: string; minutes: number; promisedAt: string | null; priority: string }
export interface Bay { id: string; name: string; kind: string; outOfUse: boolean }
export interface Load { day: string; open: boolean; planned: number; room: number }
export interface Plan { day: string; opens: string; closes: string; open: boolean; bays: Bay[]; slots: Slot[]; waiting: Waiting[]; people: Named[]; load: Load[]; canPlan: boolean }
export interface CheckCard { id: string; number: string; car: string; state: string; red: number; amber: number; offered: string | null; sentAt: string | null }
export interface Later { id: string; text: string; colour: string; foundOn: string; told: string | null; price: string | null }
export interface TyreSet { id: string; number: string; season: string; state: string; place: string | null; brand: string | null; size: string | null; least: string | null; colour: string | null }
export interface DateLine { id: string; text: string; onDate: string | null; atMeter: number | null; late: boolean; soon: boolean }
export interface Visit { id: string; number: string; problem: string; state: string; at: string; meter: number | null; total: string | null }
export interface Line { id: string; area: string | null; text: string; unit: string | null; amber: string | null; red: string | null; value: string | null; colour: string; note: string | null; faultId: string | null; price: string | null; answer: string | null; photos: string[] }
export interface Sheet { id: string; number: string; state: string; job: string; jobNumber: string; device: string; car: string; contact: string; meter: number | null; distanceUnit: string; text: string | null; answeredBy: string | null; answeredAt: string | null; sentAt: string | null; lines: Line[]; faults: { id: string; name: string; price: string }[]; page: string | null; canFloor: boolean; canDesk: boolean }
export interface OfJob { car: boolean; device: string; vehicle: string | null; page: string | null; booked: boolean; open: boolean; slots: Slot[]; checks: CheckCard[]; later: Later[]; tyres: TyreSet[]; drives: { id: string; number: string; car: string; state: string; until: string }[]; minutes: number; canPlan: boolean; canFloor: boolean; canDesk: boolean }

export const JOBS: Record<string, string> = { BOOKED: 'Booked', RECEIVED: 'Here', CHECKING: 'Being looked at', QUOTED: 'Waits for a yes', AGREED: 'To do', PARTS: 'Waits for parts', WORKING: 'At work', TESTING: 'Being tested', READY: 'Ready', RETURNED: 'Given back', CANCELLED: 'Cancelled' }
export const CHECKS: Record<string, string> = { OPEN: 'Being checked', SENT: 'Waits for the owner', ANSWERED: 'Answered' }
export const COLOURS: Record<string, string> = { GREEN: 'Good', AMBER: 'Soon', RED: 'Now', NONE: 'Not looked at' }
export const DOTS: Record<string, string> = { GREEN: 'bg-(--ui-success)', AMBER: 'bg-(--ui-warning)', RED: 'bg-(--ui-error)', NONE: 'bg-line' }
export const ANSWERS: Record<string, string> = { YES: 'Yes, do it', LATER: 'Remind me later', NO: 'No, thank you' }
export const SEASONS: Record<string, string> = { SUMMER: 'Summer', WINTER: 'Winter', ALL: 'All year' }
export const many = (n: number, one: string, more = `${one}s`) => `${n} ${n === 1 ? one : more}`

/** 95 minutes is 1 h 35 min. */
export function time(minutes: number): string {
  const h = Math.floor(minutes / 60)
  const m = minutes % 60
  return h ? `${h} h${m ? ` ${m} min` : ''}` : `${m} min`
}
/** '08:30' is 510. */
export const minutesOf = (clock: string) => Number(clock.slice(0, 2)) * 60 + Number(clock.slice(3, 5))
export const clockOf = (minutes: number) => `${String(Math.floor(minutes / 60)).padStart(2, '0')}:${String(minutes % 60).padStart(2, '0')}`
export function dayAfter(day: string, days: number): string {
  const d = new Date(`${day}T00:00:00Z`)
  d.setUTCDate(d.getUTCDate() + days)
  return d.toISOString().slice(0, 10)
}
/** A number as somebody typed it, with a point or a comma. Null when nothing is there, NaN when it is no number. */
export function numberOf(typed: string | number | null | undefined): number | null {
  const s = String(typed ?? '').trim().replace(',', '.')
  if (!s) return null
  return /^\d+(\.\d+)?$/.test(s) ? Number(s) : NaN
}
/** What a measured value means. Most things wear down to a limit. Where the red limit is above the other, more is worse. The server decides in the same way. */
export function colourOf(value: number | null, amber: string | null, red: string | null): string | null {
  if (value === null || Number.isNaN(value) || (amber === null && red === null)) return null
  const rising = amber !== null && red !== null && Number(red) > Number(amber)
  const beyond = (limit: string | null) => limit !== null && (rising ? value >= Number(limit) : value <= Number(limit))
  return beyond(red) ? 'RED' : beyond(amber) ? 'AMBER' : 'GREEN'
}
export const found = (l: { colour: string }) => l.colour === 'RED' || l.colour === 'AMBER'
/** Lines under the names of their parts of the car, in the order of the sheet. */
export function areas<T extends { area: string | null }>(lines: T[]): { name: string; lines: T[] }[] {
  const all: { name: string; lines: T[] }[] = []
  for (const l of lines) {
    const name = l.area ?? 'More'
    const one = all.find((a) => a.name === name)
    if (one) one.lines.push(l)
    else all.push({ name, lines: [l] })
  }
  return all
}
/** The hours that the plan shows: the open ones, and more when a car stands there earlier or later. */
export function hours(opens: string, closes: string, spans: { from: number; to: number }[]): { from: number; to: number } {
  const from = Math.min(minutesOf(opens), ...spans.map((s) => s.from))
  const to = Math.max(minutesOf(closes), ...spans.map((s) => s.to))
  return { from: Math.max(0, Math.floor(from / 60) * 60), to: Math.min(1440, Math.ceil(to / 60) * 60) }
}
/** Where a drop lands, in steps of a quarter of an hour. */
export function dropped(part: number, shown: { from: number; to: number }): number {
  return Math.min(1425, Math.round((shown.from + Math.max(0, Math.min(1, part)) * (shown.to - shown.from)) / 15) * 15)
}
/** What the owner agreed to so far on the page of the car. */
export const agreed = (lines: { id: string; price: string | null }[], answers: Record<string, string>) => Math.round(lines.reduce((sum, l) => sum + (answers[l.id] === 'YES' ? Number(l.price ?? 0) : 0), 0) * 1000) / 1000
/** Days and times in the zone of the workshop, for pages where nobody signs in. */
const parts = (zone: string, more: Intl.DateTimeFormatOptions) => new Intl.DateTimeFormat('en-GB', { timeZone: zone, ...more })
export const clock = (at: string, zone: string) => parts(zone, { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(new Date(at))
export const dayName = (d: string) => parts('UTC', { weekday: 'short', day: 'numeric', month: 'short' }).format(new Date(`${d}T00:00:00Z`))
export const day = (d: string) => parts('UTC', { day: 'numeric', month: 'long', year: 'numeric' }).format(new Date(`${d}T00:00:00Z`))
export const moment = (at: string, zone: string) => `${parts(zone, { weekday: 'long', day: 'numeric', month: 'long' }).format(new Date(at))}, ${clock(at, zone)}`
/** Eighths of a tank. */
export const fuel = (eighths: number | string | null | undefined) => (eighths === null || eighths === undefined ? '' : Number(eighths) === 8 ? 'full' : Number(eighths) === 0 ? 'empty' : `${Number(eighths)}/8`)
export interface Agreement { car: string; plate: string; meter: number | null; fuel: number | null; damage: string | null; terms: string | null; dayPrice: string | null; freeDistance: number | null; distancePrice: string | null; fuelPrice: string | null; distanceUnit: string; canDesk: boolean }

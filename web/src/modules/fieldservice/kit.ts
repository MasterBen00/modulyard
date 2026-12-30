export interface Card {
  id: string; number: string; kind: string; site: string; address: string | null; area: string | null; contact: string; phone: string | null; state: string; priority: string; worker: string | null; startsAt: string | null; minutes: number; dueOn: string | null; wishOn: string | null; wishPart: string | null; late: boolean; unseen: number; lat: string | null; lng: string | null; problem: string | null; access: string | null
}
export interface Span { from: string; to: string }
export interface Worker { id: string; name: string; starts: string; ends: string; works: string[]; skills: string[]; area: string | null; away: Span[] }
export interface Board { from: string; days: number; workers: Worker[]; planned: Card[]; waiting: Card[]; canPlan: boolean }
export interface Free { worker: string; name: string; at: string; km: number | null; skilled: boolean }
export interface Event { id: string; at: string; kind: 'STEP' | 'TO' | 'FROM' | 'NOTE'; text: string; who: string | null; open: boolean; fresh: boolean }
export interface Photo { id: string; file: string; moment: string; open: boolean; at: string }
export interface Line { id: string; kind: string; text: string; itemId: string | null; quantity: string; price: string; free: boolean }
export interface Check { text: string; must: boolean; result: string | null; note: string | null }
export interface About {
  kind: string; about: string | null; site: string; address: string | null; access: string | null; person: string | null; phone: string | null; lat: string | null; lng: string | null; contact: string; email: string | null; equipment: string | null; equipmentSpot: string | null; equipmentSerial: string | null; equipmentWarranty: string | null; worker: string | null; mine: boolean; needsYes: boolean; hourPrice: string | null; clock: number; mustSign: boolean
  events: Event[]; unseen: number; photos: Photo[]; parts: { item: string; name: string; wanted: string; taken: string; free: string | null }[]; stock: boolean; earlier: { id: string; number: string; kind: string; state: string; at: string | null; found: string | null; worker: string | null }[]; page: string | null; left: string; canWork: boolean; canPlan: boolean
}

export const STATES: Record<string, string> = { ASKED: 'To be planned', PLANNED: 'Planned', ON_WAY: 'On the way', WORKING: 'At work', DONE: 'Done', CANCELLED: 'Cancelled' }
export const OUTCOMES: [string, string][] = [['FIXED', 'It is finished'], ['AGAIN', 'We have to come again'], ['NOT_FIXED', 'It cannot be done'], ['NOBODY', 'Nobody was there']]
export const RESULTS: [string, string][] = [['GOOD', 'Good'], ['BAD', 'Not good'], ['NONE', 'Does not apply']]
export const MOMENTS: Record<string, string> = { BEFORE: 'Before', WORK: 'At work', AFTER: 'After', CUSTOMER: 'From the customer', SIGNED: 'Signature' }
export const PARTS: Record<string, string> = { ANY: 'any time', MORNING: 'in the morning', AFTERNOON: 'in the afternoon' }
export const OPEN = ['ASKED', 'PLANNED', 'ON_WAY', 'WORKING']
/** Colour of a visit on the board. The state is written there too. */
export const LOOKS: Record<string, string> = { PLANNED: 'border-brand bg-brand/10', ON_WAY: 'border-(--ui-warning) bg-warning/15', WORKING: 'border-(--ui-success) bg-success/15', DONE: 'border-line bg-canvas text-quiet' }

export const many = (n: number, one: string, more = `${one}s`) => `${n} ${n === 1 ? one : more}`
export const plain = (n: string | number | null | undefined) => (n === null || n === undefined || n === '' ? '' : String(Number(n)))
/** 95 minutes is 1 h 35 min. */
export function time(minutes: number): string {
  const h = Math.floor(minutes / 60)
  const m = minutes % 60
  return h ? `${h} h${m ? ` ${m} min` : ''}` : `${m} min`
}
/** '08:30' is 510. */
export const minutesOf = (clock: string) => Number(clock.slice(0, 2)) * 60 + Number(clock.slice(3, 5))
export const clockOf = (minutes: number) => `${String(Math.floor(minutes / 60)).padStart(2, '0')}:${String(minutes % 60).padStart(2, '0')}`
/** A day later or earlier. */
export function dayAfter(day: string, days: number): string {
  const d = new Date(`${day}T00:00:00Z`)
  d.setUTCDate(d.getUTCDate() + days)
  return d.toISOString().slice(0, 10)
}
/** The Monday of this week. */
export const mondayOf = (day: string) => dayAfter(day, -((new Date(`${day}T00:00:00Z`).getUTCDay() + 6) % 7))

/** The hours the board shows: those of the technicians, and wider when a visit is outside. */
export function hours(spans: { from: number; to: number }[]): { from: number; to: number } {
  const from = Math.min(8 * 60, ...spans.map((s) => s.from))
  const to = Math.max(17 * 60, ...spans.map((s) => s.to))
  return { from: Math.max(0, Math.floor(from / 60) * 60), to: Math.min(1440, Math.ceil(to / 60) * 60) }
}
/** Where a drop lands, in steps of a quarter of an hour. */
export function dropped(part: number, shown: { from: number; to: number }): number {
  const at = shown.from + Math.max(0, Math.min(1, part)) * (shown.to - shown.from)
  return Math.min(1425, Math.round(at / 15) * 15)
}
/** Visits that meet are drawn one under the other. @return the row of each */
export function rows(spans: { from: number; to: number }[]): number[] {
  const ends: number[] = []
  const order = spans.map((s, i) => ({ ...s, i })).sort((a, b) => a.from - b.from || a.i - b.i)
  const out = spans.map(() => 0)
  for (const s of order) {
    let row = ends.findIndex((e) => e <= s.from)
    if (row < 0) row = ends.length
    ends[row] = s.to
    out[s.i] = row
  }
  return out
}
/** Opens the way there in whatever map the phone uses. */
export function wayTo(a: { lat: string | null; lng: string | null; address: string | null }): string | null {
  const place = a.lat !== null && a.lng !== null ? `${Number(a.lat)},${Number(a.lng)}` : a.address
  return place ? `https://www.google.com/maps/dir/?api=1&destination=${encodeURIComponent(place)}` : null
}
/** What stops the technician from finishing, in words. */
export function open(checks: Check[]): string[] { return checks.filter((c) => c.must && !c.result).map((c) => c.text) }
/** How far a visit is, for the customer. */
export const STEPS = ['Asked', 'Planned', 'On the way', 'At work', 'Done']
export const stepOf = (state: string) => ({ ASKED: 0, PLANNED: 1, ON_WAY: 2, WORKING: 3, DONE: 4 })[state] ?? -1

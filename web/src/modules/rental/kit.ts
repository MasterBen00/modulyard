import { useQueryClient } from '@tanstack/vue-query'

export interface Line { id: string; item: string; unit: string | null; text: string; quantity: number; kit: boolean; free: boolean; buy: boolean; from: string; to: string; out: string | null; back: string | null; meter: Meter | null }
/** @property unit what the meter counts, null without one; fuel in eighths of the tank */
export interface Meter { unit: string | null; fuel: boolean; last: number | null; outMeter: number | null; outFuel: number | null }
export const TANK = ['Empty', '1/8', '1/4', '3/8', 'Half', '5/8', '3/4', '7/8', 'Full']
export interface Shown { meter: string; fuel: string }
export const reading = (hire: string, r: Shown) => ({ hire, meter: /^\d{1,9}$/.test(r.meter.trim()) ? Number(r.meter) : null, fuel: r.fuel === '' ? null : Number(r.fuel) })
export interface Asked { about: string; text: string }
export interface Picture { id: string; kind: 'PHOTO' | 'SIGNATURE'; about: string | null }
export interface Handover { id: string; kind: 'OUT' | 'BACK' | 'SWAP'; at: string; person: string | null; pictures: Picture[] }
export interface Sides { about: string | null; before: (Picture & { at?: string })[]; after: (Picture & { at?: string })[] }
/**
 * Photos of the same thing from before and after. A photo of everything stands beside every thing that has no photo of its own.
 * @param about only this thing @param extra photos added later, such as to a damage
 */
export function sideBySide(handovers: Handover[], about?: string | null, extra: Picture[] = []): Sides[] {
  const of = (kind: Handover['kind']) => handovers.filter((h) => h.kind === kind).flatMap((h) => h.pictures.filter((p) => p.kind === 'PHOTO').map((p) => ({ ...p, at: h.at })))
  const before = of('OUT')
  const back = of('BACK')
  const after = [...back, ...extra.filter((p) => p.kind === 'PHOTO' && !back.some((b) => b.id === p.id))]
  const things = about !== undefined ? [about] : [...new Set([...before, ...after].map((p) => p.about))]
  return things.map((thing) => {
    const own = (all: typeof after) => { const mine = all.filter((p) => p.about === thing); return mine.length ? mine : all.filter((p) => p.about === null) }
    return { about: thing, before: own(before), after: about !== undefined && extra.length ? after.filter((p) => extra.some((e) => e.id === p.id)) : own(after) }
  }).filter((g) => g.before.length || g.after.length)
}
export interface View {
  lines: Line[]; missing: string[]; checksOut: Asked[]; checksBack: Asked[]; photos: boolean; signer: string | null; handovers: Handover[]
  damages: { id: string; name: string; state: string; amount: string | null }[]; late: boolean; canWork: boolean; canPay: boolean; canCharge: boolean; canBill: boolean; branches: Place[]; endsIn: string | null
}
export interface Place { id: string; name: string }
export interface Step { text: string; count: number; price: string; amount: string }
export interface Charge { id: string; kind: string; text: string; from: string | null; to: string | null; quantity: number; amount: string; steps: Step[]; reason: string | null; undoes: string | null; bill: string | null; at: string; person: string | null }
export interface Money {
  charges: Charge[]; total: string; waiting: string; paid: string; left: string; deposit: string; held: string
  deposits: { kind: string; amount: string; date: string; reason: string | null; person: string | null }[]
  bills: { id: string; invoice: string | null; number: string | null; kind: string | null; state: string | null; total: string; balance: string | null }[]
  payments: { id: string; number: string; date: string; refund: boolean; amount: string; state: string; account: string }[]
  accounts: { id: string; name: string }[]; nextOn: string | null
}
export interface Taken { id: string; contract: string | null; number: string; customer: string | null; state: string | null; block: string | null; quantity: number; from: string; to: string | null; until: string | null }
export interface Row { item: string; unit: string | null; name: string; state: string | null; pieces: number | null; taken: Taken[]; branch: string | null }
export interface Calendar { from: string; days: number; timeZone: string; starts: string; daysStart: string[]; rows: Row[]; more: boolean }

export const states: Record<string, string> = { QUOTE: 'Quote', WAITING: 'Waiting for papers', RESERVED: 'Reserved', OUT: 'With the customer', BACK: 'Back, to settle', CLOSED: 'Closed', CANCELLED: 'Cancelled' }
export const orNull = (text: string | null | undefined) => (text?.trim() ? text.trim() : null)

/** Gives each thing that is taken a line of its own where times overlap, so none hides another. */
export function lanes<T extends { from: string; until: string | null }>(taken: T[]): { lane: number; taken: T }[] {
  const ends: number[] = []
  return [...taken].sort((a, b) => a.from.localeCompare(b.from)).map((t) => {
    const start = Date.parse(t.from)
    let lane = ends.findIndex((e) => e <= start)
    if (lane < 0) lane = ends.length
    ends[lane] = t.until ? Date.parse(t.until) : Infinity
    return { lane, taken: t }
  })
}

/** Where a moment is between the first and the last day shown, in percent. Days with 23 or 25 hours are as wide as others. */
export function spot(at: string | null, days: string[]): number {
  if (!at) return 100
  const time = Date.parse(at)
  const marks = days.map((d) => Date.parse(d))
  if (time <= marks[0]!) return 0
  if (time >= marks.at(-1)!) return 100
  const day = marks.findLastIndex((m) => m <= time)
  return ((day + (time - marks[day]!) / (marks[day + 1]! - marks[day]!)) / (marks.length - 1)) * 100
}

/** Forgets what the screen knows about records, so all of it is read again. */
export function useRefresh() {
  const client = useQueryClient()
  return () => Promise.all([['record'], ['list'], ['side'], ['rental']].map((queryKey) => client.invalidateQueries({ queryKey })))
}

export interface Kind { id: string; name: string; about: string | null; area: string | null; seated: boolean; price: string; left: number | null; closed: string | null }
export interface KindView extends Kind { places: number | null; sold: number; held: number; hidden: boolean }
export interface Area { name: string; rows: (string | null)[][]; wheelchair: string[]; taken: string[]; places: number }
export interface Question { id: string; text: string; kind: string; choices: string[]; each: boolean; needed: boolean }
export interface Card { id: string; name: string; state: string; startsAt: string; endsAt: string; place: string | null; sold: number; held: number; came: number; most: number | null; money: string | null; waiting: number }
export interface Money { tickets: string; received: string; planned: string; costs: string; income: string; result: string; unbilled: number }
export interface EventView { card: Card; kinds: KindView[]; address: string; letters: { at: string; subject: string; text: string; people: number; person: string | null }[]; money: Money | null; canSell: boolean; canDoor: boolean; canMoney: boolean; canEdit: boolean }
export interface Desk { id: string; name: string; state: string; startsAt: string; place: string | null; kinds: KindView[]; areas: Area[]; questions: Question[]; fee: string; accounts: { id: string; name: string }[] }
export interface Ticket { id: string; code: string; name: string; email: string | null; kind: string; area: string | null; seat: string | null; price: string; state: string; cameAt: string | null; answers: Record<string, string> }
export interface BookingView {
  id: string; number: string; state: string; eventId: string; event: string; when: string; place: string | null; rules: string | null; company: string; tickets: Ticket[]
  answers: Record<string, string>; address: string; toPay: string; canCancel: boolean; canKeep: boolean; canEdit: boolean
}
export interface Guest { id: string; code: string; name: string; buyer: string; number: string; kind: string; seat: string | null; state: string; cameAt: string | null; today: boolean; toPay: string | null }
export interface DoorView { id: string; name: string; startsAt: string; state: string; daily: boolean; came: number; all: number; guests: Guest[] }
export interface Result { result: string; code: string; name: string | null; kind: string | null; seat: string | null; before: string | null; toPay: string | null; event: string | null }
export interface Scan { code: string; at: string; anyway: boolean }

/** What somebody wants to buy, for each kind of ticket. Without seats, the best ones are given. */
export interface Pick { kind: string; places: number; seats: string[] }
export interface Reply { question: string; ticket: number | null; text: string }

export const STATES: Record<string, string> = { DRAFT: 'Not on sale', OPEN: 'On sale', CANCELLED: 'Called off' }
export const TICKETS: Record<string, string> = { HELD: 'Not sold yet', VALID: 'Valid', USED: 'Came in', CANCELLED: 'Cancelled' }
export const RESULTS: Record<string, { title: string; good: boolean }> = {
  IN: { title: 'Welcome in', good: true }, AGAIN: { title: 'Was used already', good: false }, PAY: { title: 'Not paid yet', good: false }, UNKNOWN: { title: 'No ticket of ours', good: false },
  OTHER: { title: 'For another event', good: false }, CANCELLED: { title: 'Cancelled', good: false }, NOT_SOLD: { title: 'Was never paid', good: false },
}
export const many = (n: number, one: string, more = `${one}s`) => `${n} ${n === 1 ? one : more}`
/** The kind, area and seat of a ticket. An area with the name of the kind is said once. */
export const what = (t: { kind: string; area: string | null; seat: string | null }) => [t.kind, t.area === t.kind ? null : t.area, t.seat].filter(Boolean).join(', ')

/** What all of it costs. The fee is only for bookings that cost something. */
export function price(kinds: { id: string; price: string }[], picks: Pick[], fee: string | number) {
  const cents = picks.reduce((sum, p) => sum + Math.round(Number(kinds.find((k) => k.id === p.kind)?.price ?? 0) * 1000) * p.places, 0)
  return { tickets: cents / 1000, fee: cents ? Number(fee) : 0, total: cents ? (cents + Math.round(Number(fee) * 1000)) / 1000 : 0 }
}
/** The kind of each ticket, in the order in which the server counts them. */
export const inOrder = (kinds: { id: string; name: string }[], picks: Pick[]) => picks.flatMap((p) => Array.from({ length: p.places }, () => kinds.find((k) => k.id === p.kind)?.name ?? ''))

/** The seats of an area as it is typed into the form of a hall. It has to name them as the server does. */
export function rows(area: { kind?: unknown; seatRows?: unknown; seats?: unknown; letters?: unknown; missing?: unknown }): (string | null)[][] {
  const count = Number(area.seatRows), wide = Number(area.seats)
  if (area.kind !== 'SEATS' || !(count > 0 && count <= 100 && wide > 0 && wide <= 100)) return []
  const letters = area.letters !== false
  const gone = new Set(String(area.missing ?? '').toUpperCase().split(/[\s,;]+/))
  const letter = (i: number): string => (i < 26 ? String.fromCharCode(65 + i) : letter(Math.floor(i / 26) - 1) + String.fromCharCode(65 + (i % 26)))
  return Array.from({ length: count }, (_, r) => Array.from({ length: wide }, (_, s) => { const seat = `${letters ? letter(r) : `${r + 1}-`}${s + 1}`; return gone.has(seat) ? null : seat }))
}

/** The code itself, or the address of a ticket's page that ends with it. */
export function clean(typed: string): string {
  const code = typed.trim().toUpperCase().split('/').pop()!.replace(/[^A-Z0-9]/g, '')
  return code.length === 12 ? `${code.slice(0, 4)}-${code.slice(4, 8)}-${code.slice(8)}` : code
}
/** What the door says while there is no connection, from the list it loaded before and from what it scanned since. */
export function decide(door: Listed, waiting: Scan[], typed: string, anyway = false): Result {
  const code = clean(typed)
  const g = door.guests.find((x) => x.code === code)
  const says = (result: string, more: Partial<Result> = {}): Result => ({ result, code, name: g?.name ?? null, kind: g?.kind ?? null, seat: g?.seat ?? null, before: null, toPay: null, event: null, ...more })
  if (!g) return says('UNKNOWN')
  const here = waiting.find((s) => s.code === code)
  if (here) return says('AGAIN', { before: here.at })
  if (door.daily ? g.today : g.state === 'USED') return says('AGAIN', { before: g.cameAt })
  if (g.toPay && !anyway) return says('PAY', { toPay: g.toPay })
  return says('IN', { toPay: g.toPay })
}
type Listed = { daily: boolean; guests: Guest[] }

/** An event happens on the clock of its place, wherever somebody looks at the page. */
export const clock = (at: string, zone?: string) => new Intl.DateTimeFormat('en-GB', { timeZone: zone, hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(new Date(at))
export const day = (at: string, zone?: string) => new Intl.DateTimeFormat('en-GB', { timeZone: zone, weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' }).format(new Date(at))
export function span(from: string, to: string, zone?: string): string {
  return day(from, zone) === day(to, zone) ? `${day(from, zone)}, ${clock(from, zone)} to ${clock(to, zone)}` : `${day(from, zone)}, ${clock(from, zone)}, to ${day(to, zone)}, ${clock(to, zone)}`
}

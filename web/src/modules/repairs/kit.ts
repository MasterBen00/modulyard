export interface Card {
  id: string; number: string; device: string; kind: string; contact: string; state: string; priority: string; promisedAt: string | null; late: boolean; days: number; technician: string | null; technicianName: string | null; needsYes: boolean; unseen: number; total: string; shelf: string | null; warranty: string; running: boolean; outcome: string | null; comesAt: string | null
}
export interface Person { id: string; name: string }
export interface Event { id: string; at: string; kind: 'STEP' | 'TO' | 'FROM' | 'NOTE'; text: string; who: string | null; open: boolean; fresh: boolean }
export interface Photo { id: string; file: string; moment: string; open: boolean; at: string }
export interface Kind { id: string; name: string; numberName: string | null; plate: boolean; meter: string; asksCode: boolean; things: string[]; checks: string[]; days: number | null }
export interface Fault { id: string; kind: string; name: string; model: string | null; price: string; parts: string; minutes: number | null }
export interface Start { kinds: Kind[]; faults: Fault[]; people: Person[]; terms: string | null; distanceUnit: string }

/** The places on the board, from left to right. */
export const COLUMNS: [string, string][] = [['BOOKED', 'Asked for'], ['RECEIVED', 'Came in'], ['CHECKING', 'We look at it'], ['QUOTED', 'Waits for an answer'], ['AGREED', 'Can begin'], ['PARTS', 'Waits for parts'], ['WORKING', 'On the bench'], ['TESTING', 'Being tested'], ['READY', 'Ready']]
export const STATES: Record<string, string> = { ...Object.fromEntries(COLUMNS), RETURNED: 'Given back', CANCELLED: 'Cancelled' }
export const LOOKS: [string, string][] = [['GOOD', 'Good'], ['WORN', 'Worn'], ['BAD', 'Broken'], ['UNKNOWN', 'Could not test']]
export const LOOK = Object.fromEntries(LOOKS)
export const OUTCOMES: Record<string, string> = { FIXED: 'Repaired', NOT_FIXED: 'Could not be repaired', DECLINED: 'Customer said no', KEPT: 'Left with us' }
export const MOMENTS: Record<string, string> = { BEFORE: 'Before', WORK: 'At work', AFTER: 'After', CUSTOMER: 'From the customer', SIGNED_IN: 'Signed when it came in', SIGNED_OUT: 'Signed when given back' }
export const many = (n: number, one: string, more = `${one}s`) => `${n} ${n === 1 ? one : more}`
export const plain = (n: string | number | null | undefined) => (n === null || n === undefined || n === '' ? '' : String(Number(n)))

/** Where a card may be put by hand. A price and a finished repair have their own questions. */
export function targets(state: string): string[] {
  if (state === 'READY') return []
  if (state === 'BOOKED') return ['RECEIVED', 'CHECKING']
  return COLUMNS.map(([k]) => k).filter((k) => k !== 'BOOKED' && k !== state)
}
/** 95 minutes is 1 h 35 min. */
export function time(minutes: number): string {
  const h = Math.floor(minutes / 60)
  const m = minutes % 60
  return h ? `${h} h${m ? ` ${m} min` : ''}` : `${m} min`
}
/** How far a repair is, for the customer. */
export const STEPS = ['Came in', 'Looked at', 'Agreed', 'Repair', 'Ready', 'Given back']
export function stepOf(state: string): number {
  return { BOOKED: -1, RECEIVED: 0, CHECKING: 1, QUOTED: 1, AGREED: 2, PARTS: 3, WORKING: 3, TESTING: 3, READY: 4, RETURNED: 5 }[state] ?? -1
}
/** What the chosen repairs cost together, work and parts. */
export const priceOf = (faults: Fault[], chosen: string[]) => faults.filter((f) => chosen.includes(f.id)).reduce((sum, f) => sum + Number(f.price) + Number(f.parts), 0)
/** The repairs that fit: of this kind, and of this model or any. */
export function fitting(faults: Fault[], kind: string, model: string): Fault[] {
  const typed = model.trim().toLowerCase()
  return faults.filter((f) => f.kind === kind && (!f.model || !typed || typed.includes(f.model.toLowerCase()) || f.model.toLowerCase().includes(typed)))
}
/** Days until now in words, for something that waits. */
export const waits = (days: number) => (days < 1 ? 'since today' : `since ${many(days, 'day')}`)

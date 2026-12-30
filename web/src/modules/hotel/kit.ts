export interface Room { id: string; name: string; type: string; typeName: string; floor: string | null; clean: string; stepFree: boolean; smoking: boolean; note: string | null }
export interface Guest {
  id: string; number: string; guest: string; contact: string; phone: string | null; room: string | null; roomName: string | null; clean: string | null; type: string; arrival: string; departure: string; adults: number; children: number
  state: string; comesAt: string | null; wishes: string | null; note: string | null; group: string | null; groupId: string | null; plan: string | null; registered: boolean; cards: number; visits: number; doNotDisturb: boolean
  deposit: string | null; paid: string; owes: string; inAt: string | null; outAt: string | null
}
export interface Day {
  date: string; today: string; rooms: number; blocked: number; sold: number; guests: number; breakfasts: number; dirty: number; arrivals: Guest[]; departures: Guest[]; inHouse: Guest[]
  requests: { id: string; name: string; kind: string; room: string | null; time: string | null; person: string | null }[]; closed: string | null; canEdit: boolean; canAdd: boolean; canClose: boolean; canOverride: boolean
}
export interface Bar { id: string; number: string; guest: string; room: string | null; type: string; arrival: string; departure: string; state: string; people: number; group: string | null }
export interface Off { id: string; room: string; name: string; firstDay: string; lastDay: string; reason: string }
export interface Board { from: string; days: number; today: string; rooms: Room[]; stays: Bar[]; blocks: Off[]; left: { type: string; name: string; left: number[] }[]; canEdit: boolean; canAdd: boolean }
export interface Offer { type: string; name: string; left: number; people: number; most: number; plans: { plan: string; name: string; board: string; total: string; night: string; why: string | null; freeDays: number | null; deposit: string | null }[] }

export const STATES: Record<string, string> = { OFFER: 'Offer', BOOKED: 'Booked', IN_HOUSE: 'In the hotel', OUT: 'Left', NO_SHOW: 'Did not come', CANCELLED: 'Cancelled' }
export const CLEAN: Record<string, string> = { DIRTY: 'To clean', CLEAN: 'Clean', CHECKED: 'Checked' }
export const BOARDS: Record<string, string> = { NONE: 'Only the room', BREAKFAST: 'With breakfast', HALF: 'With breakfast and dinner', FULL: 'With all meals', ALL: 'With all meals and drinks' }

export function plus(day: string, days: number): string { const d = new Date(`${day}T12:00:00Z`); d.setUTCDate(d.getUTCDate() + days); return d.toISOString().slice(0, 10) }
export const nights = (from: string, to: string) => Math.round((Date.parse(`${to}T12:00:00Z`) - Date.parse(`${from}T12:00:00Z`)) / 86_400_000)
export const many = (n: number, one: string, more = `${one}s`) => `${n} ${n === 1 ? one : more}`

/**
 * Where a stay is drawn on the board, in half days: a guest arrives in the afternoon and leaves in the morning, so one leaves and the next comes on the same day.
 * Gives null when nothing of it can be seen.
 */
export function place(from: string, days: number, arrival: string, departure: string): { left: number; width: number; before: boolean; after: boolean } | null {
  const start = nights(from, arrival) * 2 + 1
  const end = nights(from, departure) * 2 + 1
  const first = Math.max(start, 0)
  const last = Math.min(end, days * 2)
  return last <= first ? null : { left: (first / (days * 2)) * 100, width: ((last - first) / (days * 2)) * 100, before: start < 0, after: end > days * 2 }
}

/** Stays without a room, in as few lines as possible, so nothing covers anything. */
export function lanes<T extends { arrival: string; departure: string }>(stays: T[]): T[][] {
  const all: T[][] = []
  for (const s of [...stays].sort((a, b) => a.arrival.localeCompare(b.arrival))) {
    const free = all.find((lane) => lane[lane.length - 1]!.departure <= s.arrival)
    if (free) free.push(s); else all.push([s])
  }
  return all
}

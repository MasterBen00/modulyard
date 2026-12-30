import { useQueryClient } from '@tanstack/vue-query'

/** Days are plain year-month-day text, so no time zone can shift them. */
const utc = (day: string) => new Date(`${day}T00:00:00Z`)
export function addDays(day: string, days: number) {
  const next = utc(day)
  next.setUTCDate(next.getUTCDate() + days)
  return next.toISOString().slice(0, 10)
}
export const mondayOf = (day: string) => addDays(day, -((utc(day).getUTCDay() + 6) % 7))
export const dayText = (day: string, how: Intl.DateTimeFormatOptions) => new Intl.DateTimeFormat('en-GB', { ...how, timeZone: 'UTC' }).format(utc(day))
export const longDay = (day: string) => dayText(day, { weekday: 'long', day: 'numeric', month: 'long' })
export const isDay = (text: unknown): text is string => typeof text === 'string' && /^\d{4}-\d\d-\d\d$/.test(text)

/** 570 is 09:30. */
export const clock = (minute: number) => `${String(Math.floor(minute / 60)).padStart(2, '0')}:${String(minute % 60).padStart(2, '0')}`
export const minuteOf = (time: string) => Number(time.slice(0, 2)) * 60 + Number(time.slice(3, 5))
/** The day and minute it is now in a time zone. */
export function nowIn(timeZone: string) {
  const p = Object.fromEntries(new Intl.DateTimeFormat('en-GB', { timeZone, year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).formatToParts(new Date()).map((x) => [x.type, x.value]))
  return { day: `${p.year}-${p.month}-${p.day}`, minute: Number(p.hour) * 60 + Number(p.minute) }
}

/** The hours to draw: everything that is open or booked, in whole hours, and never nothing. */
export function hoursShown(open: { from: number; to: number }[]): { from: number; to: number } {
  if (!open.length) return { from: 9 * 60, to: 17 * 60 }
  return { from: Math.floor(Math.min(...open.map((o) => o.from)) / 60) * 60, to: Math.ceil(Math.max(...open.map((o) => o.to)) / 60) * 60 }
}

export interface VisitPlan { starts: string; ends: string; waiting: number; steps: { service: string; name: string; time: string; minutes: number }[]; price: string | null; fee: string | null }
/** Price and fee are only known on the page of customers. */
export interface VisitPlans { plans: VisitPlan[]; fee: string | null }
export interface FreeDay { date: string; times: string[] }
export interface ClassDate { id: string; date: string; time: string; left: number; capacity: number }
export interface Free { days: FreeDay[]; sessions: ClassDate[]; zone: string; first?: string; last?: string }
export interface Reason { code: string; text: string; neutral: string; resource: string | null }
export const zoneName = (zone: string) => zone.replaceAll('_', ' ')

/** After a change here: the calendar, the record, its lists and panels all show it. */
export function useRefresh() {
  const client = useQueryClient()
  return () => Promise.all(['record', 'list', 'side', 'bookings'].map((key) => client.invalidateQueries({ queryKey: [key] })))
}

export interface Money {
  price: string; deposit: string; depositDue: string; paid: string; left: string; kept: string | null; giveBack: string; billable: string | null
  payments: { id: string; number: string; date: string; refund: boolean; amount: string; state: string; account: string }[]
  invoice: { id: string; number: string | null; state: string; total: string; balance: string } | null
  accounts: { id: string; name: string }[]
  consent: { agreedFee: string; agreedAt: string; waivedAt: string | null } | null
}

export interface Block { resource: string; date: string; from: number; to: number; prepare: number; clean: number; kind: 'BOOKING' | 'SESSION' | 'HOLD' | 'BUSY'; id: string | null; version: number | null; title: string; about: string | null; state: string | null; canMove: boolean }
export interface DeskResource { id: string; branch: string | null; name: string; kind: 'PERSON' | 'ROOM' | 'THING'; zone: string; days: { date: string; open: { from: number; to: number }[]; off: string | null }[] }
export interface Desk { branches: { id: string; name: string }[]; today: string; resources: DeskResource[]; blocks: Block[] }

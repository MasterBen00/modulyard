import { useQueryClient } from '@tanstack/vue-query'
import { today } from '../../core/format'

export interface Balance { typeId: string; name: string; paid: boolean; halfDays: boolean; mayOverdraw: boolean; earned: string; used: string; expired: string; balance: string; waiting: string }
export interface Session { id: string; from: string | null; to: string | null; source: string }
export interface Figures {
  date: string; shift: string | null; plannedMinutes: number; expectedMinutes: number; presentMinutes: number; workedMinutes: number; lateMinutes: number; earlyMinutes: number; overtimeMinutes: number
  dayOff: boolean; holiday: string | null; paidLeave: string; unpaidLeave: string; absent: string; incomplete: boolean
}
export interface Totals { plannedDays: number; workedDays: number; expectedMinutes: number; workedMinutes: number; lateMinutes: number; earlyMinutes: number; overtimeMinutes: number; absentDays: string; incompleteDays: number }
export interface Request { type: string; id: string; employeeId: string; employee: string; title: string; state: string; about: string; days: string | null; amount: string | null; currency: string | null; at: string }
export interface Step { id: string; name: string; employeeId: string; employee: string; kind: string; assignee: string | null; dueOn: string; done: boolean; mine: boolean }
export interface Receipt { id: string; name: string; contentType: string; size: number }
export interface Away { day: string; names: string[] }
export interface Detail { values: Record<string, unknown>; labels: Record<string, string>; own: boolean; mayDecide: boolean; mayTakeBack: boolean; conflicts: Away[]; balances: Balance[]; receipts: Receipt[]; before: Session[] }

export const states: Record<string, { title: string; color: 'neutral' | 'warning' | 'success' | 'error' }> = {
  DRAFT: { title: 'Draft', color: 'neutral' }, WAITING: { title: 'Waiting', color: 'warning' }, APPROVED: { title: 'Approved', color: 'success' }, REFUSED: { title: 'Not approved', color: 'error' },
  CANCELLED: { title: 'Taken back', color: 'neutral' }, REPAID: { title: 'Paid back', color: 'success' },
}
export const contractKinds: Record<string, string> = { PERMANENT: 'Permanent', FIXED: 'Fixed time', PART_TIME: 'Part time', TRAINEE: 'Trainee', CASUAL: 'Casual' }
export const wageKinds: Record<string, string> = { MONTHLY: 'a month', WEEKLY: 'a week', DAILY: 'a day', HOURLY: 'an hour' }
export const jobKinds: Record<string, string> = { JOINED: 'Joined', TRANSFER: 'Transfer', PROMOTION: 'Promotion', CHANGE: 'Change', CONFIRMED: 'Confirmed after probation', LEFT: 'Left', CAME_BACK: 'Came back' }

/** 450 becomes "7:30". */
export const hours = (minutes: number) => `${Math.floor(minutes / 60)}:${String(minutes % 60).padStart(2, '0')}`
export const days = (n: string | number) => `${Number(n)} ${Number(n) === 1 ? 'day' : 'days'}`
export const iconFor = (type: string) => (type === 'hr.leave_request' ? 'i-lucide-tree-palm' : type === 'hr.claim' ? 'i-lucide-receipt' : 'i-lucide-clock-alert')

/** Days are plain text such as "2027-01-31", and never shift with a time zone. */
export function plus(day: string, n: number): string {
  const date = new Date(`${day}T00:00:00Z`)
  date.setUTCDate(date.getUTCDate() + n)
  return date.toISOString().slice(0, 10)
}
export const monday = (day = today()) => plus(day, -((new Date(`${day}T00:00:00Z`).getUTCDay() + 6) % 7))
export const week = (first: string, n = 7) => Array.from({ length: n }, (_, i) => plus(first, i))
export const weekday = (day: string, style: 'short' | 'long' = 'short') => new Intl.DateTimeFormat('en', { weekday: style, timeZone: 'UTC' }).format(new Date(`${day}T00:00:00Z`))
export const monthTitle = (month: string) => new Intl.DateTimeFormat('en', { month: 'long', year: 'numeric', timeZone: 'UTC' }).format(new Date(`${month}-01T00:00:00Z`))

export function useRefresh() {
  const client = useQueryClient()
  return () => Promise.all(['hr', 'record', 'list', 'side', 'my-tasks'].map((key) => client.invalidateQueries({ queryKey: [key] })))
}

export interface SentFile { id: string; name: string; size: number }
export const opinions: Record<string, string> = { YES: 'Yes', UNSURE: 'Not sure', NO: 'No' }

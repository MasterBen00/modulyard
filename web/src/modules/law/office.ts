import { useQuery } from '@tanstack/vue-query'
import { post } from '../../core/api'
import type { Rec } from '../../core/records/types'

export type Amount = string | number
export type Option = { id: string; name: string }
export interface DateEntry {
  id: string; kind: string; name: string; dueOn: string; atTime: string | null; court: string | null; place: string | null
  people: string | null; state: string; critical: boolean; confirmedAt: string | null; reason: string | null
  shared: boolean; addedBy: string; matterId: string; matter?: string; matterNumber?: string; number?: string
}
export interface WorkEntry {
  id: string; date: string; name: string; kind: string; person: string; minutes: number; chargedMinutes: number
  hourly: Amount; amount: Amount; receiptId: string | null; billId: string | null
}
export interface Bill {
  id: string; date: string; state: string; total: Amount; balance: Amount | null; reason: string | null
  fees: Amount; expenses: Amount; adjustment: Amount; invoiceId: string | null; number: string | null
}
export interface Movement {
  id: string; number: string; kind: string; amount: Amount; reason: string; askedBy: string; askedOn: string
  postedOn: string | null; rejectedAt: string | null; reversesId: string | null
}
export interface FileEntry {
  id: string; number: string | null; name: string; kind: string; shared: boolean; addedAt: string; sentAt: string | null
  revokedAt: string | null; acceptedAt: string | null; acceptedBy: string | null; signature: string | null
}
export interface Party {
  id: string; role: string; name: string; formerNames: string[]; email: string | null; phone: string | null
}
export interface MatterData {
  personId: string; today: string; currency: string; team: string[]; portalOpen: boolean
  parties: Party[]; dates: DateEntry[]; work: WorkEntry[]; bills: Bill[]; trust: Movement[]; documents: FileEntry[]
  timer: { matterId: string; startedAt: string } | null; trustBalance: Amount | null
}
export interface MatterProps { record: Rec; data: MatterData; path: string; refresh: () => Promise<unknown> }
export const STATES: Record<string, string> = { ASKED: 'Asked', OPEN: 'Open', WAITING: 'Waiting', CLOSED: 'Closed', DECLINED: 'Declined', DONE: 'Done', WITHDRAWN: 'Withdrawn', DRAFT: 'Draft', ISSUED: 'Issued', CANCELLED: 'Cancelled' }
export const ROLES: Record<string, string> = { CLIENT: 'Client', OTHER_SIDE: 'Other side', WITNESS: 'Witness', COUNSEL: 'Lawyer', OTHER: 'Other' }
export const MOVES: Record<string, string> = { RECEIPT: 'Receipt', PAYMENT: 'Payment', BILL: 'Pay a bill', CORRECTION: 'Correction' }
export const FILES: Record<string, string> = { LETTER: 'Letter', ENGAGEMENT: 'Engagement letter', UPLOAD: 'Office file', CLIENT_UPLOAD: 'From the client', RECEIPT: 'Expense receipt' }
export const options = (values: Record<string, string>) => Object.entries(values).map(([id, name]) => ({ id, name }))
export const newKey = () => crypto.randomUUID()
export const active = (state: unknown) => state === 'OPEN' || state === 'WAITING'
export const words = (value: string | boolean | undefined) => typeof value === 'string' ? value.trim() || null : null
export const split = (value: string | boolean | undefined) => String(value || '').split(/[\n,]+/).map((s) => s.trim()).filter(Boolean)
export const day = (value: string) => new Intl.DateTimeFormat('en-GB', { dateStyle: 'medium', timeZone: 'UTC' }).format(new Date(value + 'T00:00:00Z'))
export function shift(value: string, days: number) {
  const at = new Date(value + 'T00:00:00Z')
  at.setUTCDate(at.getUTCDate() + days)
  return at.toISOString().slice(0, 10)
}
export function useChoices(type: string, enabled = true) {
  // Law record names will be available in the generated client after type generation.
  return useQuery({
    queryKey: ['list', type, 'law-choices'], enabled,
    queryFn: async () => (await post<{ rows: Rec[] }>(`/api/records/${type}/find`, { size: 100 }))
      .rows.map((r) => ({ id: r.id, name: String(r.values.name) })),
  })
}

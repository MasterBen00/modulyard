import { useQueryClient } from '@tanstack/vue-query'
import { post } from '../../core/api'

export interface Line { id: string; kind: string; holder: string | null; place: string | null; from: string; until: string | null; dueBackOn: string | null; condition: string | null; note: string | null; signedBy: string | null; signed: boolean }
export interface Small { id: string; number: string; name: string }
export interface Holding { now: Line | null; placeId: string | null; partOf: Small | null; parts: Small[]; history: Line[]; canGive: boolean }

export interface Terms { method: string; residual: string | null; depreciateFrom: string | null; startRule: string | null; lifeMonths: number | null; ratePercent: string | null; meterId: string | null; lifeUnits: string | null }
export interface Change { id: string; kind: string; date: string; cost: string; depreciation: string; bookValue: string; about: string; entryId: string | null; entry: string | null; billId: string | null; undoneOn: string | null; undoEntry: string | null; undoEntryId: string | null; person: string | null }
export interface Worth { cost: string; depreciated: string; residual: string; bookValue: string; terms: Terms; started: boolean; changes: Change[]; plan: { month: string; amount: string; bookValue: string }[]; note: string | null; canPost: boolean; canUndo: string | null; building: boolean; surplus: string }
export interface BillLine { id: string; bill: string; date: string; supplierId: string; supplier: string; description: string; left: string }

export interface MeterView { id: string; name: string; unit: string; reading: string | null; total: string | null; readOn: string | null }
export interface PlanView { id: string; name: string; nextOn: string | null; nextAt: string | null; unit: string | null; order: string | null; orderId: string | null; late: boolean }
export interface WorkView { type: string; id: string; number: string; title: string; state: string; priority: string; dueOn: string | null; finishedOn: string | null; reportedAt: string | null; cost: string | null }
export interface Care { warrantyUntil: string | null; underWarranty: boolean; meters: MeterView[]; plans: PlanView[]; open: WorkView[]; done: WorkView[]; canRead: boolean; canPlan: boolean }

export interface Order { warrantyUntil: string | null; warrantyTerms: string | null; supplierId: string | null; supplier: string | null; ask: boolean; canWork: boolean; waiting: string | null; delivery: string | null; deliveryId: string | null; deliveryType: string | null; downtime: string | null }

export interface AuditLine { assetId: string; number: string; name: string; serial: string | null; holder: string | null; result: 'WAITING' | 'FOUND' | 'MISSING' | 'UNEXPECTED'; foundAt: string | null; foundBy: string | null; corrected: boolean; registeredAt: string | null }
export interface Audit { id: string; version: number; name: string; place: string; date: string; state: 'OPEN' | 'DONE'; lines: AuditLine[]; expected: number; found: number; missing: number; unexpected: number; toCorrect: number; canCount: boolean; canCorrect: boolean }

export const conditions: Record<string, string> = { NEW: 'New', GOOD: 'Good', WORN: 'Worn', DAMAGED: 'Damaged' }
export const priorities: Record<string, string> = { LOW: 'Low', NORMAL: 'Normal', HIGH: 'High', URGENT: 'Urgent' }
export const methods: Record<string, string> = { NONE: 'Does not lose value', STRAIGHT: 'The same amount each month', DECLINING: 'A yearly % of what is left', UNITS: 'By use, from a meter' }
export const happened: Record<string, string> = { START: 'Added', GIVE: 'Handed over', RETURN: 'Taken back', MOVE: 'Moved', COUNT: 'Corrected after an audit' }
export const workStates: Record<string, string> = { NEW: 'New', TAKEN: 'Taken', OPEN: 'Open', STARTED: 'Started', DONE: 'Done' }

/** Forgets what the screen knows about records, so all of it is read again. */
export function useRefresh() {
  const client = useQueryClient()
  return () => Promise.all([['record'], ['list'], ['side']].map((queryKey) => client.invalidateQueries({ queryKey })))
}

/** The number in a scanned address, or the text itself. */
export const codeIn = (text: string) => decodeURIComponent(/\/asset\/find\/([^/?#]+)/.exec(text)?.[1] ?? text).trim()

export async function upload(type: string, id: string, files: File[]) {
  for (const file of files) {
    const form = new FormData()
    form.append('file', file)
    await post(`/api/files/of/${type}/${id}`, form)
  }
}

/** Empty text means nothing was filled in. */
export const orNull = (text: string | null | undefined) => (text?.trim() ? text.trim() : null)

/** "Mar 2026" for any day of that month. */
export const monthOf = (date: string) => new Intl.DateTimeFormat('en-GB', { month: 'short', year: 'numeric', timeZone: 'UTC' }).format(new Date(`${date.slice(0, 7)}-01T00:00:00Z`))

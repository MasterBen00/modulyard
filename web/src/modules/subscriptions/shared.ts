import { useQueryClient } from '@tanstack/vue-query'
import { formatNumber } from '../../core/format'

export const API = '/api/m/subscriptions'

export interface Line { kind: 'TIME' | 'COUPON' | 'CREDIT' | 'USAGE' | 'SETUP'; description: string; quantity: string; price: string; discount: string | null; amount: string }
/** One that is only a preview has no id. */
export interface Bill { id: string | null; kind: 'PERIOD' | 'CHANGE' | 'STOP'; madeOn: string; from: string; to: string; lines: Line[]; net: string; tax: string; rounding: string; total: string; invoiceId: string | null; document: 'INVOICE' | 'CREDIT' | null; number: string | null; state: string | null; balance: string | null; dueOn: string | null }
export interface Part { planId: string; name: string; priceVersion: number; quantity: number; perPerson: boolean; unit: string | null }
export interface Usage { unit: string; used: string; included: string; prepaid: string }
export interface Attempt { invoice: string; invoiceId: string; step: number; kind: 'CHARGE' | 'REMINDER'; state: 'ASKED' | 'PAID' | 'REFUSED' | 'SENT'; amount: string; on: string; error: string | null }
/** @property wouldEnd the last day when notice is given today */
export interface Contract { id: string; number: string; until: string; noticeBy: string | null; leavesOn: string | null; wouldEnd: string; renewMonths: number; leastUsage: string | null; increase: string | null; moreOn: string | null }
export interface Overview { contract: Contract | null; today: string; next: Bill | null; problem: string | null; bills: Bill[]; usage: Usage[]; attempts: Attempt[]; owed: string; automatic: boolean; canRun: boolean; canRetryBilling: boolean }
export interface Preview { bill: Bill | null; monthlyBefore: string; monthlyAfter: string }
export interface Price { id: string; number: number; kind: 'FIXED' | 'PERSON' | 'USAGE'; basePrice: string; unitPrice: string; unit: string | null; included: string; stepping: 'NONE' | 'VOLUME' | 'GRADUATED'; steps: { upTo: string | null; price: string }[]; setupFee: string; startsOn: string; archived: boolean; current: boolean; customers: number; monthly: string }

/** How a bill stands, in one or two words. */
export function standing(b: Bill): string {
  if (!b.document) return Number(b.total) ? 'Test' : 'Nothing to pay'
  if (b.document === 'CREDIT') return b.state === 'PAID' ? 'Given back' : 'Used next time'
  return b.state === 'PAID' ? 'Paid' : Number(b.balance) < Number(b.total) ? 'Partly paid' : 'Open'
}

/** Such as "10.00 for each person, 5 included". */
export function priceText(p: Price, money: (value: string) => string): string {
  const what = p.unit ?? (p.kind === 'PERSON' ? 'person' : 'unit')
  const parts: string[] = []
  if (Number(p.basePrice) || p.kind === 'FIXED') parts.push(money(p.basePrice))
  if (p.kind !== 'FIXED') {
    parts.push(p.stepping === 'NONE' ? `${money(p.unitPrice)} for each ${what}` : p.steps.map((s) => `${s.upTo ? `up to ${formatNumber(s.upTo)}` : 'more'}: ${money(s.price)}`).join(', ') + ` for each ${what}${p.stepping === 'VOLUME' ? ', the reached step counts for all' : ''}`)
    if (Number(p.included)) parts.push(`${formatNumber(p.included)} included`)
  }
  if (Number(p.setupFee)) parts.push(`${money(p.setupFee)} to set up`)
  return parts.join(', ')
}

/** After a change here the record, its lists and its panels all show it. */
export function useRefresh() {
  const client = useQueryClient()
  return () => Promise.all(['record', 'list', 'side', 'subscriptions'].map((key) => client.invalidateQueries({ queryKey: [key] })))
}

/** Why customers leave. The server knows the same list. */
export const REASONS = [['PRICE', 'Too expensive'], ['UNUSED', 'Not used enough'], ['MISSING', 'Something was missing'], ['OTHER_FIRM', 'Went to somebody else'], ['SERVICE', 'Not happy with the service'], ['CLOSED', 'Business closed or moved'], ['OTHER', 'Something else']] as const

export interface Visit { name: string; door: string; at: string; refused: string | null; card: string }
/** A code in groups of four after its first letter, easier to read out. */
export const apart = (code: string) => `${code[0]}${code.slice(1).replace(/(.{4})/g, ' $1')}`

export interface BoxView {
  rhythm: string; goods: { item: string; name: string; unit: string; quantity: string }[]; nextOn: string | null; following: string | null; earliest: string | null; sendTo: string | null; waits: string | null; canRun: boolean
  boxes: { id: string; number: number; dueOn: string; contents: string; state: 'READY' | 'SENT' | 'CANCELLED'; sentOn: string | null; documentType: string | null; documentId: string | null }[]
}

/** A plan on the public page. */
export interface OpenPlan { id: string; name: string; about: string | null; period: string; perPerson: boolean; price: string; usage: string | null; setup: string | null; trial: number }

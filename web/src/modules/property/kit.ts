import { useQueryClient } from '@tanstack/vue-query'

export interface Step { text: string; amount: string }
export interface Charge { id: string; kind: 'RENT' | 'FEE' | 'UTILITY' | 'SHARED' | 'OTHER'; text: string; from: string; to: string; amount: string; steps: Step[]; reason: string | null; undone: boolean; invoice: string | null; cost: string | null; at: string; person: string | null }
export interface Money {
  charges: Charge[]; waiting: string; owed: string; unused: string; deposit: string; held: string
  deposits: { kind: string; amount: string; date: string; reason: string | null; person: string | null }[]
  invoices: { id: string; number: string; kind: string; state: string; date: string; dueOn: string | null; total: string; balance: string }[]
  payments: { id: string; number: string; date: string; refund: boolean; amount: string; state: string; account: string }[]
  accounts: Account[]
}
export interface Account { id: string; name: string }
export interface LeaseView {
  fees: { from: string; text: string; amount: string; tax: string | null; reason: string | null; person: string | null }[]
  rents: { from: string; rent: string; kind: 'START' | 'YEARLY' | 'AGREED'; reason: string | null; person: string | null }[]
  money: Money; checks: { id: string; name: string; state: string }[]; over: boolean; canPay: boolean; canCharge: boolean; canBill: boolean
}
export interface Ready { contact: string; name: string; lease: string | null; unit: string | null; place: string; amount: string; charges: number; from: string }
export interface Late { contact: string; name: string; lease: string | null; place: string; invoice: string; number: string; dueOn: string; balance: string }

export const orNull = (text: string | null | undefined) => (text?.trim() ? text.trim() : null)

/** The charges of one period under one heading, newest first. */
export function periods(charges: Charge[]): { from: string; to: string; charges: Charge[]; total: number }[] {
  const found = new Map<string, Charge[]>()
  for (const c of charges) found.set(c.from, [...(found.get(c.from) ?? []), c])
  return [...found.values()].map((list) => ({ from: list[0]!.from, to: list.reduce((a, c) => (c.to > a ? c.to : a), ''), charges: list, total: list.reduce((a, c) => a + Number(c.amount), 0) })).sort((a, b) => b.from.localeCompare(a.from))
}

/** Forgets what the screen knows about records, so all of it is read again. */
export function useRefresh() {
  const client = useQueryClient()
  return () => Promise.all([['record'], ['list'], ['side'], ['property']].map((queryKey) => client.invalidateQueries({ queryKey })))
}

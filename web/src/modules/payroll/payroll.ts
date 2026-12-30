import { useQueryClient } from '@tanstack/vue-query'
import { formatDate, formatNumber } from '../../core/format'

export interface Rate { name: string; value: string; since: string; source: string | null }
export interface Why { from: string | null; to: string | null; formula: string; uses: Record<string, string>; amount: string; since: string | null; source: string | null; rates: Rate[] }
export interface Item { code: string; title: string; kind: 'EARNING' | 'DEDUCTION' | 'EMPLOYER' | 'STEP'; section: string; amount: string; why: Why[] }
export interface TaxNote {
  rule: string; since: string; source: string | null; group: string; yearFrom: string; yearTo: string; paidBefore: string; now: string; expected: string; withheldBefore: string; paysLeft: number; without?: string | null; amount: string; exempt: boolean
  year: { pay: string; exempt: string; taxable: string; free: string; bands: { income: string; percent: string; tax: string }[]; gross: string; rebate: string; minimum: string; tax: string }
}
export interface Slip {
  person: { code: string; name: string; position: string | null; department: string | null; joinedOn: string; leftOn: string | null }
  currency: string; from: string; to: string; lines: Item[]; tax: TaxNote | null
  parts: { from: string; to: string; wageKind: string; amount: string; structureName: string; since: string; values: Record<string, string> }[]
  sums: { earnings: string; paidBack: string; deductions: string; net: string; employer: string; cost: string }
}
export interface Paper { id: string; number: string; name: string; runId: string; state: string; slip: Slip }
export interface Told { employeeId: string | null; level: 'STOP' | 'LOOK'; code: string; text: string }
export interface Overview {
  people: { slipId: string; employeeId: string; name: string; number: string; department: string | null }[]
  skipped: { employeeId: string; name: string; reason: string; later: boolean }[]
  warnings: Told[] | null; stops: number; looks: number; mayApprove: boolean; previous: { id: string; name: string } | null
}
export interface Compared {
  people: { slipId: string | null; employeeId: string; name: string; earnings: string | null; paidBack: string | null; deductions: string | null; net: string | null; before: string | null }[]
  lines: { title: string; kind: string; amount: string; before: string }[]
}
export interface Name { name: string; about: string; what: 'GIVEN' | 'RATE' | 'QUANTITY' }

export const SALARY = 'hr.salary.view'
export const states: Record<string, { title: string; color: 'neutral' | 'warning' | 'success' }> = {
  DRAFT: { title: 'Trial', color: 'neutral' }, WAITING: { title: 'Waiting for approval', color: 'warning' }, APPROVED: { title: 'Approved', color: 'success' }, PAID: { title: 'Paid', color: 'success' },
}
export const wageKinds: Record<string, string> = { MONTHLY: 'a month', WEEKLY: 'a week', DAILY: 'a day', HOURLY: 'an hour' }

/** "house_rent" reads as "house rent". */
export const words = (name: string) => name.replaceAll('_', ' ')
/** An exact fraction such as 346.153846… is shown short. The full number stays on the payslip. */
export const short = (n: string) => { const text = formatNumber(n, undefined); return text.includes('.') && text.split('.')[1]!.length > 4 ? formatNumber(Number(n).toFixed(4)) : text }
/** 127.5333 hours read as 127:32. */
export const clock = (hours: string) => { const minutes = Math.round(Number(hours) * 60); return `${Math.floor(minutes / 60)}:${String(minutes % 60).padStart(2, '0')}` }
export const range = (from: string, to: string) => (from === to ? formatDate(from) : `${formatDate(from)} to ${formatDate(to)}`)
/** Money as text is compared as numbers only for its sign. */
export const difference = (now: string | null, before: string | null) => Number(now ?? 0) - Number(before ?? 0)

/** A name for formulas, made from a title: "House rent" gives "house_rent". */
export const nameFrom = (title: string) => title.toLowerCase().replace(/[^a-z0-9]+/g, '_').replace(/^[^a-z]+|_+$/g, '').slice(0, 40)

/** People with the same warning are named together. */
export function together(told: Told[], names: (id: string) => string) {
  const all = new Map<string, { level: Told['level']; text: string; people: { id: string; name: string }[] }>()
  for (const t of told) {
    const one = all.get(t.level + t.text) ?? { level: t.level, text: t.text, people: [] }
    if (t.employeeId) one.people.push({ id: t.employeeId, name: names(t.employeeId) })
    all.set(t.level + t.text, one)
  }
  return [...all.values()].sort((a, b) => Number(b.level === 'STOP') - Number(a.level === 'STOP'))
}

/** The words in a formula that are not functions. */
export const usedNames = (formula: string) => [...new Set(formula.toLowerCase().match(/[a-z][a-z0-9_]*/g) ?? [])].filter((w) => !['min', 'max', 'round', 'if', 'and', 'or', 'not'].includes(w))

export function useRefresh() {
  const client = useQueryClient()
  return () => Promise.all(['payroll', 'record', 'list', 'side'].map((key) => client.invalidateQueries({ queryKey: [key] })))
}

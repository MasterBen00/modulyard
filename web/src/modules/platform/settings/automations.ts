import type { Field } from '../../../core/records/types'

export interface Condition { field: string; operator: string; value: unknown; days: number | null; label: string | null }
export interface Settings { person: string | null; title: string | null; text: string | null; days: number | null; to: string | null; toField: string | null; field: string | null; value: unknown; address: string | null; label: string | null }
export interface Rule { name: string; type: string; startsWhen: keyof typeof whens; conditions: Condition[]; action: keyof typeof actions; settings: Settings; once: boolean; active: boolean }
export interface SavedRule extends Rule { id: string; worksAs: string; lastRunAt: string | null; failed: number; revision: number }
export interface Run { id: string; recordId: string; recordName: string; status: 'waiting' | 'done' | 'failed'; result: string | null; attempts: number; at: string; canRepeat: boolean }

export const whens = { CREATED: 'is added', CHANGED: 'is changed', SAVED: 'is added or changed', DAILY: 'fits, each morning' }
export const actions = { TASK: 'Add a task', NOTICE: 'Send a notification', EMAIL: 'Send an email', FIELD: 'Change a field', WEBHOOK: 'Tell another program' }
export const actionIcons = { TASK: 'i-lucide-list-checks', NOTICE: 'i-lucide-bell', EMAIL: 'i-lucide-mail', FIELD: 'i-lucide-pencil', WEBHOOK: 'i-lucide-webhook' }

export const noSettings = (): Settings => ({ person: null, title: null, text: null, days: null, to: null, toField: null, field: null, value: null, address: null, label: null })

/** Only what the chosen action uses, so nothing left over from another choice is saved. */
export function tidy(action: Rule['action'], s: Settings): Settings {
  const keep: Record<Rule['action'], (keyof Settings)[]> = {
    TASK: ['person', 'title', 'days', 'label'], NOTICE: ['person', 'text', 'label'], EMAIL: ['title', 'text', s.toField ? 'toField' : 'to'], FIELD: ['field', 'label', s.days === null ? 'value' : 'days'], WEBHOOK: ['address'],
  }
  return { ...noSettings(), ...Object.fromEntries(keep[action].map((k) => [k, s[k] === '' ? null : s[k]])) }
}

/** "3 days ago", "today", "in 5 days". */
export const fromToday = (days: number) => (days === 0 ? 'today' : days < 0 ? `${-days} ${days === -1 ? 'day' : 'days'} ago` : `in ${days} ${days === 1 ? 'day' : 'days'}`)

export const changeable = (f: Field) => !f.readOnly && f.kind !== 'LINES' && f.kind !== 'FILE' && f.kind !== 'MOMENT'

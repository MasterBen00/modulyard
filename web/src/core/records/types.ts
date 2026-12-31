import { queryOptions } from '@tanstack/vue-query'
import { get } from '../api'
import type { Place } from './layout'
import { formatDate, formatMoment, formatMoney, formatNumber, today } from '../format'

export type Kind = 'TEXT' | 'LONG_TEXT' | 'EMAIL' | 'PHONE' | 'WHOLE_NUMBER' | 'DECIMAL' | 'MONEY' | 'DATE' | 'MOMENT' | 'YES_NO' | 'CHOICE' | 'TAGS' | 'LINK' | 'FILE' | 'LINES'

export interface Field {
  name: string
  title: string
  /** What somebody could type, taken out of the title. */
  example?: string
  kind: Kind
  required: boolean
  readOnly: boolean
  search: boolean
  inList: boolean
  choices: { value: string; title: string }[]
  linkTo: string | null
  linkWhere: string | null
  lines: Field[]
  custom: boolean
  start: string | null
  only: { field: string; values: string[] } | null
  formula: string | null
}

/** Some fields of their own count only for some records. */
export const counts = (field: Field, values: Values) => {
  if (!field.only) return true
  const other = String(values[field.only.field] ?? '')
  return field.only.values.length ? field.only.values.includes('*') || field.only.values.includes(other) : !!other && other !== 'false'
}
/** The currency of an amount in this record, or nothing when it is our own. */
export const currencyOf = (field: Field, values?: Values) => {
  const code = field.kind === 'MONEY' && field.only && values?.[field.only.field]
  return typeof code === 'string' && /^[A-Za-z]{3}$/.test(code) ? code.toUpperCase() : undefined
}
/** A title such as "Price in its currency" says which one when the record is known. */
/** The title above a column. What a form explains after it, such as "Name. Left empty, we choose one", is of no use there. */
export const headingOf = (field: { title: string }) => field.title.replace(/(\. (?=[A-Z])|,? such as:? ).*$/, '')

export const titleOf = (field: Field, values?: Values) => { const code = currencyOf(field, values); return code ? field.title.replace('its currency', code) : field.title }
/** What a number is called in a formula, the same way the server names it. */
export const word = (field: Field) => (field.custom ? field.name.slice(7) : field.name.replace(/([A-Z])/g, '_$1').toLowerCase())

export interface RecordType {
  key: string
  title: string
  pluralTitle: string
  icon?: string | null
  nameField: string
  sort: string
  fields: Field[]
  canCreate: boolean
  canEdit: boolean
  canArchive: boolean
  canExport: boolean
  layout: Place[] | null
}

export type Values = Record<string, unknown>
export interface Rec { id: string; version: number; archived: boolean; values: Values; labels: Record<string, string> }
export interface One { record: Rec; lockReason: string | null; actions: { key: string; title: string; confirm: boolean }[]; /** For this very record, as a role can cover only some. */ canEdit: boolean; canArchive: boolean }
export interface Filter { field: string; operator: string; value: unknown }
export interface ListState { search: string; filters: Filter[]; sort: string; archived: boolean; columns: string[]; view?: 'list' | 'group' | 'board' | 'calendar'; by?: string }
export interface Group { value: unknown; label: string | null; count: number }

const typed: Kind[] = ['TEXT', 'LONG_TEXT', 'EMAIL', 'PHONE', 'WHOLE_NUMBER', 'DECIMAL', 'MONEY', 'TAGS']
const plain = (field: Field): Field => {
  const [, title, example] = (typed.includes(field.kind) && /^(.+?),? such as:? (.+)$/.exec(field.title)) || []
  return { ...field, ...(title ? { title, example } : {}), lines: (field.lines ?? []).map(plain) }
}
/** "Not before, such as 09:00" is a good hint in an empty box and a bad name for a column. */
export const plainTitles = (types: RecordType[]) => types.map((t) => ({ ...t, fields: t.fields.map(plain) }))

export const typesQuery = queryOptions({ queryKey: ['types'], queryFn: async () => plainTitles(await get<RecordType[]>('/api/records')), staleTime: 60_000 })

export const isNumber = (field: Field) => ['WHOLE_NUMBER', 'DECIMAL', 'MONEY'].includes(field.kind)

/** @param values the record it is in, for amounts in another currency */
export function show(field: Field, value: unknown, label?: string, values?: Values): string {
  if (value === null || value === undefined || value === '') return ''
  switch (field.kind) {
    case 'TAGS': return (value as string[]).join(', ')
    case 'MONEY': return formatMoney(value as string, currencyOf(field, values))
    case 'WHOLE_NUMBER': case 'DECIMAL': return formatNumber(value as string)
    case 'DATE': return formatDate(value as string)
    case 'MOMENT': return formatMoment(value as string)
    case 'YES_NO': return value ? 'Yes' : 'No'
    case 'CHOICE': return field.choices.find((c) => c.value === value)?.title ?? String(value)
    case 'LINK': return label ?? 'Unknown'
    case 'FILE': return 'File'
    default: return String(value)
  }
}

const operatorTitles: Record<string, string> = {
  is: 'is', not: 'is not', contains: 'contains', more: 'is more than', less: 'is less than', at_least: 'is at least', at_most: 'is at most', empty: 'is empty', filled: 'is filled in',
}

export function operators(field: Field): { value: string; title: string }[] {
  const keys = isNumber(field) ? ['is', 'more', 'less', 'at_least', 'at_most', 'empty', 'filled']
    : field.kind === 'DATE' ? ['is', 'less', 'more', 'at_least', 'at_most', 'empty', 'filled']
    : field.kind === 'YES_NO' ? ['is']
    : field.kind === 'TAGS' ? ['is', 'empty', 'filled']
    : field.kind === 'FILE' ? ['empty', 'filled']
    : field.kind === 'CHOICE' || field.kind === 'LINK' ? ['is', 'not', 'empty', 'filled']
    : ['contains', 'is', 'empty', 'filled']
  const dates: Record<string, string> = { less: 'is before', more: 'is after', at_least: 'is on or after', at_most: 'is on or before' }
  return keys.map((value) => ({ value, title: (field.kind === 'DATE' && dates[value]) || (field.kind === 'TAGS' && value === 'is' && 'has any of') || operatorTitles[value]! }))
}

/** A link that opens a new record with these fields filled in. Nothing is saved until the person does. */
export const newWith = (type: string, values: Values, labels: Record<string, string> = {}) => ({ path: `/r/${type}/new`, query: { with: JSON.stringify({ values, labels }) } })

/** What a field holds in a new record or line. */
export const startOf = (f: Field) => (f.kind === 'LINES' ? [] : f.start ? (f.start === 'TODAY' ? today() : f.start) : f.kind === 'YES_NO' && !f.custom ? false : null)

const LINKABLE = ['LINES', 'TAGS', 'LONG_TEXT', 'FILE']
/** Fields of the records that a field links to, named as in "contactId>city". */
export function linkedFields(types: RecordType[], link: Field): Field[] {
  const target = link.kind === 'LINK' ? types.find((t) => t.key === link.linkTo) : undefined
  return (target?.fields ?? []).filter((f) => !LINKABLE.includes(f.kind)).map((f) => ({ ...f, name: `${link.name}>${f.name}`, title: `${f.title} (${link.title.toLowerCase()})` }))
}

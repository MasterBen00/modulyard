import { queryOptions } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { formatMoney, formatNumber } from '../../core/format'
import type { Field, Filter, Kind } from '../../core/records/types'

export interface ReportView { key: string; title: string; about: string; questions: Field[] }
export interface Row { values: unknown[]; look: 'NORMAL' | 'HEADING' | 'TOTAL'; indent: number; link: string | null }
export interface Result { columns: { title: string; kind: Kind }[]; rows: Row[]; note: string | null; problem: string | null }
export interface Made { title: string; answers: Record<string, unknown>; cut: boolean; result: Result; madeAt: string }
export const reportsQuery = queryOptions({ queryKey: ['reports'], queryFn: () => get<ReportView[]>('/api/reports') })

export interface Figure { key: string; module: string; title: string; about: string; kind: Kind; better: 'MORE' | 'LESS' | 'NEITHER'; onDay: boolean; average: boolean }
export interface FigureValue { from: string; to: string; value: string | null; beforeFrom: string; beforeTo: string; before: string | null; yearBefore: string | null; target: string | null; link: string | null; madeAt: string }
export interface Point { from: string; to: string; value: string | null; before: string | null }
export interface Trend { step: 'DAY' | 'WEEK' | 'MONTH' | 'YEAR'; points: Point[]; madeAt: string }
export const figuresQuery = queryOptions({ queryKey: ['figures'], queryFn: () => get<Figure[]>('/api/figures'), staleTime: 60_000 })

export type Look = 'LINE' | 'BAR' | 'TABLE' | 'FUNNEL' | 'FLOW' | 'SHADES' | 'MAP'
/** What a report can show beside its table. */
export const looks: [Look, string][] = [['TABLE', 'Nothing, only the table'], ['BAR', 'Bars'], ['FUNNEL', 'Steps, how many went on'], ['SHADES', 'Shaded table, for two groups'], ['FLOW', 'Flow from the first group to the second'], ['MAP', 'Map of the world, by country']]
export interface Widget { kind: 'NUMBER' | 'TREND' | 'TARGET' | 'REPORT'; title: string | null; figure: string | null; report: string | null; answers: Record<string, string>; look: Look | null; width: number; height: number }
export interface Dashboard { key: string; name: string; ready: boolean; mine: boolean; owner: string | null; shared: boolean; version: number; widgets: Widget[] }
export const dashboardsQuery = queryOptions({ queryKey: ['dashboards'], queryFn: () => get<Dashboard[]>('/api/dashboards') })

export interface Measure { how: 'COUNT' | 'SUM' | 'AVERAGE' | 'LOWEST' | 'HIGHEST'; field: string | null }
export interface By { field: string; step: 'DAY' | 'WEEK' | 'MONTH' | 'QUARTER' | 'YEAR' | null }
/** A column worked out from the others, which are called a, b, c and so on. */
export interface Extra { title: string; formula: string; kind: 'NUMBER' | 'MONEY' | 'PERCENT' }
export interface Definition {
  source: string; columns: string[]; by: By[]; across: boolean; measures: Measure[]; filters: (Filter & { label?: string })[]
  period: { field: string; preset: string; from: string | null; to: string | null } | null; compare: 'NONE' | 'BEFORE' | 'YEAR'; sort: string | null; look: Look; extra?: Extra[]
}
export interface Saved { id: string; name: string; about: string | null; mine: boolean; owner: string; shared: boolean; version: number; definition: Definition }
export interface OwnMade { result: Result; from: string | null; to: string | null; madeAt: string }
export const savedQuery = queryOptions({ queryKey: ['saved-reports'], queryFn: () => get<Saved[]>('/api/saved-reports') })

export const PRESETS: [string, string][] = [
  ['TODAY', 'Today'], ['YESTERDAY', 'Yesterday'], ['LAST_7', 'Last 7 days'], ['LAST_30', 'Last 30 days'], ['THIS_MONTH', 'This month'], ['LAST_MONTH', 'Last month'],
  ['THIS_QUARTER', 'This quarter'], ['LAST_QUARTER', 'Last quarter'], ['THIS_YEAR', 'This financial year'], ['LAST_YEAR', 'Last financial year'], ['LAST_12', 'Last 12 months'],
]
export const presetTitle = (key: string) => PRESETS.find((p) => p[0] === key)?.[1] ?? 'Chosen days'

export const showFigure = (figure: Pick<Figure, 'kind'>, value: string | null) => (value === null ? 'Nothing yet' : figure.kind === 'MONEY' ? formatMoney(value) : formatNumber(value))

/** How much more or less, in percent. Null when there is nothing to compare with. */
export function change(now: string | null, before: string | null): number | null {
  if (now === null || before === null || !Number(before)) return null
  return Math.round(((Number(now) - Number(before)) / Math.abs(Number(before))) * 1000) / 10
}
export const isGood = (figure: Pick<Figure, 'better'>, percent: number) => (figure.better === 'NEITHER' || !percent ? null : (percent > 0) === (figure.better === 'MORE'))

import { company } from './session'

const locale = () => (company.value?.numberFormat === 'south_asian' ? 'en-IN' : 'en-GB')

/** Takes the exact text from the server. Intl reads it as a decimal, so large amounts are not rounded. */
export function formatNumber(value: string | number | null | undefined, decimals?: number): string {
  if (value === null || value === undefined || value === '') return ''
  return new Intl.NumberFormat(locale(), {
    minimumFractionDigits: decimals ?? 0,
    maximumFractionDigits: decimals ?? 6,
  }).format(value as unknown as number)
}

/** For small places: 12.9K instead of 12,934. The exact number must be near. */
export const formatShort = (value: string | number) => (Math.abs(Number(value)) < 10_000 ? formatNumber(value, Number(value) % 1 ? 1 : 0) : new Intl.NumberFormat(locale(), { notation: 'compact', maximumFractionDigits: 1 }).format(Number(value)))

export function currencyDecimals(code = company.value?.currencyCode ?? 'USD'): number {
  return new Intl.NumberFormat('en', { style: 'currency', currency: code }).resolvedOptions().maximumFractionDigits ?? 2
}

export const formatMoney = (value: string | number | null | undefined, code?: string) => {
  const text = formatNumber(value, currencyDecimals(code))
  return text && code ? `${code} ${text}` : text
}

/** Whether this is a real day, written year-month-day. Addresses can hold anything, also 30 February. */
export function isDay(text: unknown): text is string {
  if (typeof text !== 'string' || !/^\d{4}-\d\d-\d\d$/.test(text)) return false
  const day = new Date(`${text}T00:00:00Z`)
  return !Number.isNaN(day.getTime()) && day.toISOString().startsWith(text)
}

const months = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']

/** @param value year-month-day; no time zone is involved, so the day never shifts */
export function formatDate(value: string | null | undefined): string {
  if (!value) return ''
  const [y, m, d] = value.slice(0, 10).split('-') as [string, string, string]
  switch (company.value?.dateFormat) {
    case 'dd/MM/yyyy': return `${d}/${m}/${y}`
    case 'MM/dd/yyyy': return `${m}/${d}/${y}`
    case 'yyyy-MM-dd': return `${y}-${m}-${d}`
    default: return `${Number(d)} ${months[Number(m) - 1]} ${y}`
  }
}

/** Shows a moment in the company's own time zone. */
export function formatMoment(value: string | null | undefined): string {
  if (!value) return ''
  const parts = Object.fromEntries(new Intl.DateTimeFormat('en-GB', {
    timeZone: company.value?.timeZone, year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
  }).formatToParts(new Date(value)).map((p) => [p.type, p.value]))
  return `${formatDate(`${parts.year}-${parts.month}-${parts.day}`)}, ${parts.hour}:${parts.minute}`
}

/** A moment as the clock on the company's wall shows it, 2026-01-31T09:30, which is what a date and time input wants. */
export function toWallClock(value: string | null | undefined, timeZone = company.value?.timeZone): string {
  if (!value) return ''
  const p = Object.fromEntries(new Intl.DateTimeFormat('en-GB', { timeZone, year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).formatToParts(new Date(value)).map((x) => [x.type, x.value]))
  return `${p.year}-${p.month}-${p.day}T${p.hour}:${p.minute}`
}

/** The moment at which the company's wall clock shows this time. */
export function fromWallClock(value: string, timeZone = company.value?.timeZone): string | null {
  if (!value) return null
  const wanted = Date.parse(`${value.slice(0, 16)}Z`)
  let at = wanted
  // The second round corrects days on which the clocks change.
  for (let i = 0; i < 2; i++) at += wanted - Date.parse(`${toWallClock(new Date(at).toISOString(), timeZone)}Z`)
  return new Date(at).toISOString()
}

export const today = () => new Intl.DateTimeFormat('en-CA', { timeZone: company.value?.timeZone }).format(new Date())

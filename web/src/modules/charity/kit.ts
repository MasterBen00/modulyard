export interface Named { id: string; name: string }
export interface Short { id: string; number: string; date: string; name: string; amount: string; state: string; what: string | null }
export interface Balance { id: string; name: string; restricted: boolean; opening: string; in: string; out: string; left: string }
export interface Desk { accounts: Named[]; funds: Named[]; appeals: Named[]; grants: Named[]; tax: boolean; currency: string }
export interface Row { key: string; contactId: string | null; name: string; email: string; amount: string; kind: 'MONEY' | 'GOODS'; what: string; to: string; tax: boolean; expected: boolean; requestId: string }
export interface Today {
  month: string | null; lastYear: string | null; givers: number; regular: string | null; funds: Balance[]; canTake: boolean; thank: Short[]
  appeals: { id: string; name: string; raised: string; goal: string | null; endsOn: string | null }[]
  shifts: { id: string; name: string; startsAt: string; endsAt: string; place: string | null; coming: number; needed: number }[]
  todo: { title: string; count: number; type: string; field: string; operator: string; value: string | null }[]
}
export interface Giving { amounts: { amount: string; text: string | null }[]; payNow: boolean; cards: boolean; howToPay: string | null; taxText: string | null; taxPercent: string | null }
export interface Shift { id: string; name: string; startsAt: string; endsAt: string; place: string | null; about: string | null; skill: string | null; onlyChecked: boolean; free: number; mine: boolean; refused: string | null }

export const EVERY: Record<string, string> = { MONTH: 'each month', QUARTER: 'every three months', YEAR: 'each year' }
export const STATES: Record<string, string> = { EXPECTED: 'Expected', RECEIVED: 'Received', RETURNED: 'Given back', CANCELLED: 'Did not come', NEW: 'Not paid yet', ACTIVE: 'Running', PAUSED: 'Paused', ENDED: 'Ended', GIVEN: 'Given', UNDONE: 'Taken back', COMING: 'Comes', CAME: 'Came', MISSED: 'Did not come', WAITING: 'Waits for us', OPEN: 'Open', CLOSED: 'Closed' }
export const METHODS: Record<string, string> = { CASH: 'Cash', BANK: 'Bank transfer', CARD: 'Card', CHEQUE: 'Cheque', WALLET: 'Mobile wallet', OTHER: 'Other' }
export const many = (n: number, one: string, more = `${one}s`) => `${n} ${n === 1 ? one : more}`

/** An amount as somebody typed it, with a point or a comma, or null when it is none. */
export function amountOf(typed: string): number | null {
  const s = typed.replace(/[\s']/g, '')
  const plain = /,\d{1,2}$/.test(s) && !s.includes('.') ? s.replace(',', '.') : s.replace(/,(?=\d{3}(\D|$))/g, '')
  return /^\d+(\.\d+)?$/.test(plain) && Number(plain) > 0 ? Number(plain) : null
}
/** How far a goal is reached, in percent. The bar stops when it is full, the number does not. */
export function reached(raised: string | number, matched: string | number, goal: string | number | null) {
  const share = Number(goal) > 0 ? ((Number(raised) + Number(matched)) / Number(goal)) * 100 : 0
  return { percent: Math.floor(share + 1e-9), bar: Math.min(100, Math.max(0, share)) }
}
/** What the tax office adds to a gift. */
export const withTax = (amount: number, percent: string | null) => Math.round(amount * Number(percent ?? 0)) / 100
export const newRow = (): Row => ({ key: crypto.randomUUID(), contactId: null, name: '', email: '', amount: '', kind: 'MONEY', what: '', to: '', tax: false, expected: false, requestId: crypto.randomUUID() })
export const used = (r: Row) => !!(r.amount.trim() || r.name.trim() || r.contactId || r.what.trim() || r.email.trim())
/** What the table adds up to. Lines without a proper amount do not count. */
export const total = (rows: Row[]) => Math.round(rows.reduce((sum, r) => sum + (amountOf(r.amount) ?? 0), 0) * 1000) / 1000
/** One line of the table as the server takes it. What it is for is chosen as "appeal:id", "fund:id" or "grant:id". */
export function sent(r: Row) {
  const [kind, id] = r.to.split(':')
  const said = (s: string) => s.trim() || null
  return { contactId: r.contactId, name: said(r.name), email: said(r.email), phone: null, kind: r.kind, amount: amountOf(r.amount), what: said(r.what), fundId: kind === 'fund' ? id : null, appealId: kind === 'appeal' ? id : null, grantId: kind === 'grant' ? id : null, reference: null, note: null, anonymous: false, tax: r.tax, expected: r.expected, requestId: r.requestId }
}
/** A day without a time, the same everywhere. */
export const day = (d: string) => new Intl.DateTimeFormat('en-GB', { timeZone: 'UTC', day: 'numeric', month: 'long', year: 'numeric' }).format(new Date(`${d.slice(0, 10)}T00:00:00Z`))
const parts = (zone: string, more: Intl.DateTimeFormatOptions) => new Intl.DateTimeFormat('en-GB', { timeZone: zone, ...more })
export const clock = (at: string, zone: string) => parts(zone, { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(new Date(at))
export const when = (from: string, to: string, zone: string) => `${parts(zone, { weekday: 'long', day: 'numeric', month: 'long' }).format(new Date(from))}, ${clock(from, zone)} to ${clock(to, zone)}`
/** Gifts of one year, for the statement of that year. */
export const ofYear = <T extends { date: string }>(gifts: T[], year: number) => gifts.filter((g) => g.date.startsWith(`${year}-`)).sort((a, b) => a.date.localeCompare(b.date))

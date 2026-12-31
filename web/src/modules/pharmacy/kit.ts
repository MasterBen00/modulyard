export interface Named { id: string; name: string }
export interface Card { id: string; number: string; patient: string; state: string; since: string; medicines: number; open: number; controlled: boolean; cold: boolean; toPay: string | null }
export interface Board {
  preparing: Card[]; ready: Card[]; due: { id: string; number: string; patient: string; on: string; asked: boolean }[]
  requests: { id: string; about: string; patient: string; text: string | null; at: string; prescription: string | null }[]; fridges: number; books: number
}
export interface RxLine { id: string; medicine: string; name: string; quantity: string; left: string; refills: number; dose: string; days: number | null; noSwap: boolean; controlled: boolean; free: string | null; same: Named[] }
export interface Before { id: string; number: string; date: string; state: string }
export interface RxView { id: string; usable: boolean; why: string | null; current: string | null; lines: RxLine[]; fills: Before[] }
export interface FillLine {
  id: string; medicine: string; name: string; form: string | null; strength: string | null; quantity: string; dose: string; days: number | null; lots: string[]; price: string; patientPays: string; planPays: string; free: string | null; controlled: boolean; cold: boolean; place: string | null; warnings: string | null; leaflet: string | null
  same: Named[]; batches: { number: string; expiresOn: string | null; free: string }[]
}
export interface Finding { id: string; kind: string; serious: boolean; text: string; answer: string | null; answeredBy: string | null; answeredAt: string | null }
export interface FillView {
  id: string; number: string; state: string; patientId: string; patient: string; bornOn: string | null; prescription: string; prescriptionId: string; doctor: string; plan: string | null; lines: FillLine[]; findings: { all: number; open: number; serious: boolean; list: Finding[] }
  total: string; patientPays: string; planPays: string; toPay: string; controlled: boolean; canCheck: boolean; canGive: boolean; canPrice: boolean; pharmacy: string; labelNote: string | null; date: string; givenTo: string | null; givenAt: string | null
}
export interface BookLine { id: string; at: string; kind: string; change: string; balance: string; text: string | null; witness: string | null; person: string | null; fill: string | null; fillNumber: string | null }
export interface Fridge { id: string; name: string; lowest: string; highest: string; everyHours: number; degrees: string | null; good: boolean | null; at: string | null; late: boolean }

export const STATES: Record<string, string> = { PREPARING: 'Being made ready', READY: 'Lies ready', GIVEN: 'Handed out', CANCELLED: 'Cancelled' }
export const FINDINGS: Record<string, string> = { ALLERGY: 'Allergy', TOGETHER: 'Not together', DOUBLE: 'Twice the same', AGE: 'Age', EARLY: 'Early', UNKNOWN: 'Allergies not known', NOT_CHECKED: 'Could not be compared' }
export const BOOK: Record<string, string> = { IN: 'Came in', OUT: 'Handed out or left', BACK: 'Came back', COUNT: 'Counted', DESTROYED: 'Destroyed' }

export const many = (n: number, one: string, more = `${one}s`) => `${n} ${n === 1 ? one : more}`
/** Reads what somebody typed, with a point or a comma. @return null when it is no number */
export function typed(text: string): number | null {
  const plain = text.trim().replace(',', '.')
  return /^-?\d{1,9}(\.\d{1,6})?$/.test(plain) ? Number(plain) : null
}
export const plain = (n: string | number) => String(Number(n))
/** Whole years on this day. */
export function age(bornOn: string, today: string): number {
  const years = Number(today.slice(0, 4)) - Number(bornOn.slice(0, 4))
  return today.slice(5) < bornOn.slice(5) ? years - 1 : years
}
/** What is on the shelf is not enough for these lines. The same medicine may be there twice. */
export function short(lines: { medicine: string; quantity: string | number; free: string | null }[]): string[] {
  const wanted = new Map<string, number>()
  for (const l of lines) wanted.set(l.medicine, (wanted.get(l.medicine) ?? 0) + Number(l.quantity))
  return [...new Set(lines.filter((l) => l.free !== null && wanted.get(l.medicine)! > Number(l.free)).map((l) => l.medicine))]
}

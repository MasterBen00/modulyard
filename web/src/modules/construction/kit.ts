export interface SiteCard { id: string; number: string; name: string; client: string | null; address: string | null; startsOn: string | null; endsOn: string | null; defects: number; lateDefects: number; questions: number; lateQuestions: number; variations: number; sheets: number; today: boolean }
export interface Row { id: string; number: string; name: string; about: string | null; due: string | null; late: boolean; state: string }
export interface Plan { id: string; code: string; name: string; trade: string | null; revision: string; issuedOn: string; file: string | null; kind: string | null }
export interface Overview {
  id: string; number: string; name: string; client: string | null; address: string | null; state: string; startsOn: string | null; endsOn: string | null
  sheets: { id: string; number: string; date: string; state: string; hours: string }[]; questions: Row[]; defects: Row[]; inspections: Row[]; variations: Row[]; drawings: Plan[]
  machines: { id: string; name: string; state: string; hiredUntil: string | null; checkOn: string | null; soon: boolean }[]; incidents: Row[]; safeDays: number | null; unmeasured: number; seesMoney: boolean
}
export interface Pin { id: string; number: string; name: string; place: string | null; state: string; urgent: boolean; x: string; y: string }
export interface Drawing { id: string; project: string; projectName: string; code: string; name: string; revision: string; state: string; file: string | null; kind: string | null; pins: Pin[]; revisions: { id: string; revision: string; issuedOn: string; state: string }[] }
export interface Part { section: string; value: string; budget: string; measuredValue: string; earned: string; spent: string; plannedHours: string; hours: string }
export interface Costs { id: string; name: string; parts: Part[]; value: string; variations: string; budget: string; earned: string; spent: string; paid: string; invoiced: string; toCome: string; committed: string; expected: string; profit: string }
export interface EstimateLine { section?: string | null; quantity: string; cost?: string | null; price?: string | null; optional?: boolean; chosen?: boolean }

export const WORDS: Record<string, string> = { DRAFT: 'Not sent', SENT: 'Waits for an answer', ANSWERED: 'Answered', CLOSED: 'Closed', AGREED: 'Agreed', REFUSED: 'Refused', OPEN: 'Open', FIXED: 'Repaired, look at it', DONE: 'Good', APPROVED: 'Approved', WON: 'Won', LOST: 'Lost' }
export const STAGES: [string, string][] = [['BUILDING', 'While building'], ['HANDOVER', 'At handover'], ['WARRANTY', 'In the warranty']]
export const RESULTS: [string, string][] = [['GOOD', 'Good'], ['BAD', 'Not good'], ['NONE', 'Does not apply']]
export const INCIDENTS: Record<string, string> = { ACCIDENT: 'Accident', NEAR_MISS: 'Almost went wrong', DAMAGE: 'Damage', TALK: 'Safety talk' }

export const many = (n: number, one: string, more = `${one}s`) => `${n} ${n === 1 ? one : more}`
/** @return how much of it, from 0 to 100, or null when there is nothing to compare with */
export const percent = (part: string | number, all: string | number) => (Number(all) ? Math.round((Number(part) / Number(all)) * 100) : null)

/** What each part of an estimate brings, in the order of the lines. Extras count once the client chose them. */
export function sections(lines: EstimateLine[]): { name: string; price: number; cost: number; extras: number }[] {
  const out = new Map<string, { name: string; price: number; cost: number; extras: number }>()
  for (const l of lines) {
    const name = l.section || 'Work'
    const s = out.get(name) ?? { name, price: 0, cost: 0, extras: 0 }
    const price = Number(l.quantity) * Number(l.price ?? 0)
    if (l.optional && !l.chosen) s.extras += price
    else { s.price += price; s.cost += Number(l.quantity) * Number(l.cost ?? 0) }
    out.set(name, s)
  }
  return [...out.values()]
}
/** Where somebody touched a picture, from 0 to 1. */
export function spot(at: { x: number; y: number }, box: { left: number; top: number; width: number; height: number }): { x: number; y: number } {
  const part = (n: number, from: number, size: number) => Math.round(Math.max(0, Math.min(1, size ? (n - from) / size : 0)) * 10_000) / 10_000
  return { x: part(at.x, box.left, box.width), y: part(at.y, box.top, box.height) }
}
/** A pin says how far a defect is with its colour. The list beside the drawing says it in words. */
export const pinLook = (p: Pin) => (p.state === 'DONE' ? 'bg-(--ui-success)' : p.state === 'FIXED' ? 'bg-(--ui-warning)' : 'bg-(--ui-error)')
/** What the client pays with the extras that are ticked now. */
export function together(total: number, extras: { id: string; value: number; optional: boolean }[], ticked: string[]): number {
  return total + extras.filter((l) => l.optional && ticked.includes(l.id)).reduce((sum, l) => sum + l.value, 0)
}

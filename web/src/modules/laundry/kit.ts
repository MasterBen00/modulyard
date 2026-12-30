export const API = '/api/laundry'
export const STATES: Record<string, string> = { WORK: 'In work', READY: 'Ready', PART: 'Part collected', OUT: 'Collected', CANCELLED: 'Cancelled' }
export const SERVICES: Record<string, string> = { WASH: 'Wash', DRY_CLEAN: 'Dry clean', IRON: 'Iron', REPAIR: 'Repair' }
export const plural = (n: number, one: string, many = one + 's') => `${n} ${n === 1 ? one : many}`
export const words = (s: string) => s.split(/[\n,]+/).map((x) => x.trim()).filter(Boolean)
export const textOrNull = (s: string) => s.trim() || null
export const decimal = (s: string) => textOrNull(s.replace(',', '.'))
export const rateName = (r: Rate) => `${r.name} · ${SERVICES[r.service]} · per ${r.unit === 'KG' ? 'kg' : 'piece'}`
export const tags = (s: string) => [...new Set(s.split(/\s+/).map((x) => x.trim().toUpperCase()).filter(Boolean))]
export const tagLink = (tag: string) => `/laundry/scan?tag=${encodeURIComponent(tag)}`
export function addDays(day: string, n: number) {
  const d = new Date(day + 'T00:00:00Z')
  d.setUTCDate(d.getUTCDate() + n)
  return d.toISOString().slice(0, 10)
}

export interface Named { id: string; name: string }
export interface Rate extends Named { service: string; unit: 'PIECE' | 'KG'; price: string }
export interface Piece extends Named {
  tag: string; service: string; quantity: string; step: string; progress: number; place: string | null; missing: boolean; handedOut: boolean; writtenOff: boolean
  colour: string | null; brand: string | null; stains: string | null; damage: string | null; photo: string | null
}
export interface Order {
  id: string; number: string; state: string; promisedOn: string; total: string; paid: string; accountSale: boolean
  address: string; storageText: string | null; missing: string[]; pieces: Piece[]
}
export interface Window extends Named { day: string; starts: string; ends: string; free: number }
export interface Settings {
  days: number[]; closed: string[]; piecesADay: number; leadDays: number; expressPercent: string
  steps: string[]; bookingOpen: boolean; reminderDays: number; storageText: string | null; texts: boolean
}


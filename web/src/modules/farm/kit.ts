export interface Named { id: string; name: string }
export interface Goods { item: string; name: string; quantity: string; unit: string }
export interface Task { id: string; number: string; title: string; kind: string; state: string; dueOn: string; doneAt: string | null; person: string | null; place: string | null; result: string | null; hours: string | null; goods: Goods[]; late: boolean; planting: string | null; field: string | null; herd: string | null }
export interface Bar { id: string; title: string; crop: string; field: string; fieldId: string; state: string; area: string; from: string; to: string | null; expected: string | null; harvested: string; unit: string; harvestFrom: string | null; waitReason: string | null }
export interface Group { id: string; name: string; species: string; heads: number; most: number | null; place: string | null; each: boolean; item: string | null; itemName: string | null; unit: string | null; today: string; milkFrom: string | null; meatFrom: string | null; waitReason: string | null; apart: string[] }
export interface Beast { id: string; tag: string; name: string | null; herd: string | null; on: string | null; text: string | null }
export interface Event { day: string; kind: string; animal: string | null; number: string | null; text: string | null; person: string | null }
export interface Treated { id: string; number: string; day: string; product: string; dose: string | null; reason: string; milkFrom: string | null; meatFrom: string | null }

export const KINDS: Record<string, string> = { SOIL: 'Work the soil', SOW: 'Sow or plant', FERTILISE: 'Fertilise', SPRAY: 'Spray', WATER: 'Water', WEED: 'Weed', PRUNE: 'Prune or tie', LOOK: 'Look for pests and illness', HARVEST: 'Harvest', FEED: 'Feed', CLEAN: 'Clean', CARE: 'Care for animals', REPAIR: 'Repair', OTHER: 'Other' }
export const ICONS: Record<string, string> = { SOIL: 'i-lucide-shovel', SOW: 'i-lucide-sprout', FERTILISE: 'i-lucide-leaf', SPRAY: 'i-lucide-spray-can', WATER: 'i-lucide-droplets', WEED: 'i-lucide-flower', PRUNE: 'i-lucide-scissors', LOOK: 'i-lucide-search', HARVEST: 'i-lucide-wheat', FEED: 'i-lucide-utensils', CLEAN: 'i-lucide-brush', CARE: 'i-lucide-heart-pulse', REPAIR: 'i-lucide-wrench', OTHER: 'i-lucide-notebook-pen' }
/** What people read on the page of a harvest. */
export const DONE: Record<string, string> = { SOIL: 'The soil was worked', SOW: 'Sown or planted', FERTILISE: 'Fertilised', SPRAY: 'Protected against pests or illness', WATER: 'Watered', WEED: 'Weeded', PRUNE: 'Pruned or tied' }
export const STATES: Record<string, string> = { PLANNED: 'Planned', GROWING: 'Growing', HARVEST: 'Being harvested', DONE: 'Finished', FAILED: 'Lost', CANCELLED: 'Cancelled' }
export const EVENTS: Record<string, string> = { WEIGHT: 'Weighed', BRED: 'Mated', PREGNANT: 'Carries young', EMPTY: 'Carries no young', BIRTH: 'Birth', MOVED: 'Moved', CAME: 'Came', LEFT: 'Left', COUNT: 'Counted', NOTE: 'Note' }
export const GONE: Record<string, string> = { SOLD: 'Sold', SLAUGHTERED: 'Slaughtered', DEAD: 'Died', LOST: 'Lost' }
export const PLACES: Record<string, string> = { FIELD: 'Field', GREENHOUSE: 'Greenhouse', ORCHARD: 'Orchard', PASTURE: 'Pasture', BARN: 'Barn', POND: 'Pond', OTHER: 'Other' }
export const many = (n: number, one: string, more = `${one}s`) => `${n} ${n === 1 ? one : more}`

/** A number as somebody typed it, with a point or a comma. Null when nothing is there, -1 when it is no number, so that the server says what is wrong. */
export function numberOf(typed: string | number | null | undefined): number | null {
  const s = String(typed ?? '').trim().replace(',', '.')
  if (!s) return null
  return /^\d+(\.\d+)?$/.test(s) ? Number(s) : -1
}
const dayOf = (d: string) => Date.parse(`${d}T00:00:00Z`) / 86_400_000
export const days = (from: string, to: string) => dayOf(to) - dayOf(from)
/** Where a planting lies in the year, in percent. Without an end it is drawn for 90 days. */
export function span(from: string, to: string | null, year: number): { left: number; width: number } {
  const first = dayOf(`${year}-01-01`)
  const all = dayOf(`${year + 1}-01-01`) - first
  const a = Math.max(0, dayOf(from) - first)
  const b = Math.min(all, (to ? dayOf(to) : dayOf(from) + 90) + 1 - first)
  return { left: (a / all) * 100, width: Math.max(0.6, (Math.max(b, a) - a) / all * 100) }
}
/** Bars that lie on each other in time go into rows below each other. */
export function rows<T extends { from: string; to: string | null }>(bars: T[]): T[][] {
  const all: T[][] = []
  const end = (b: T) => (b.to ? dayOf(b.to) : dayOf(b.from) + 90)
  for (const b of [...bars].sort((x, y) => x.from.localeCompare(y.from))) {
    const row = all.find((r) => end(r[r.length - 1]!) < dayOf(b.from))
    if (row) row.push(b)
    else all.push([b])
  }
  return all
}
/** How much of the expected harvest is in, from 0 to 100. */
export const part = (harvested: string, expected: string | null) => (Number(expected) > 0 ? Math.min(100, Math.round((Number(harvested) / Number(expected)) * 100)) : null)
export const ago = (day: string, today: string) => { const n = days(day, today); return n === 0 ? 'today' : n === 1 ? 'yesterday' : n > 1 ? `${n} days ago` : n === -1 ? 'tomorrow' : `in ${-n} days` }
/** For pages where nobody signs in. */
export const longDay = (d: string) => new Intl.DateTimeFormat('en-GB', { timeZone: 'UTC', day: 'numeric', month: 'long', year: 'numeric' }).format(new Date(`${d}T00:00:00Z`))

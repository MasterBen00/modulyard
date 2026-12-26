import type { Values } from '../../core/records/types'

export interface Scanned { kind: 'PLACE' | 'ITEM' | 'LOT'; item: string | null; itemName: string | null; unit: string | null; unitName: string | null; quantity: string | null; lot: string | null; tracking: string | null; location: string | null; locationName: string | null }
export interface Work { type: string; field: 'received' | 'picked' | 'counted' }

const lots = (line: Values) => (line.lots as string[] | null) ?? []

/**
 * Adds one scanned thing to the lines of a document.
 * @param place where someone is counting, or null
 * @returns the line that changed, or a sentence that says why none did
 */
export function count(work: Work, lines: Values[], s: Scanned, place: string | null): number | string {
  const of = lines.map((line, i) => ({ line, i })).filter(({ line }) => line.itemId === s.item && (!place || work.field !== 'counted' || line.locationId === place))
  if (!of.length) return `${s.itemName} is not on this list.`
  if (work.field === 'counted') {
    if (s.tracking !== 'NONE' && !s.lot) return `Scan the ${s.tracking === 'SERIAL' ? 'serial' : 'batch'} number of ${s.itemName}.`
    const hit = of.find(({ line }) => !s.lot || String(line.lot ?? '').toLowerCase() === s.lot.toLowerCase())
    if (!hit) return `${s.itemName} ${s.lot} is not on this list. Add a line for it on the count itself.`
    if (s.tracking === 'SERIAL' && Number(hit.line.counted)) return `${s.lot} was already counted.`
    hit.line.counted = String(Number(hit.line.counted ?? 0) + Number(s.quantity))
    return hit.i
  }
  if (s.lot && of.some(({ line }) => s.tracking === 'SERIAL' && lots(line).includes(s.lot!) && Number(line[work.field]) >= lots(line).length)) return `${s.lot} was already scanned.`
  const amount = (line: Values) => (line.unitId === s.unit ? 1 : Number(s.quantity))
  const hit = of.find(({ line }) => (!s.lot || s.tracking === 'SERIAL' || !lots(line).length || lots(line).includes(s.lot)) && Number(line[work.field] ?? 0) + amount(line) <= Number(line.quantity))
  if (!hit) return `Everything of ${s.itemName} is here already.`
  if (s.tracking === 'SERIAL' && !s.lot) return `Scan the serial number of ${s.itemName}.`
  hit.line[work.field] = String(Number(hit.line[work.field] ?? 0) + amount(hit.line))
  if (s.lot && !lots(hit.line).includes(s.lot)) hit.line.lots = [...lots(hit.line), s.lot]
  return hit.i
}

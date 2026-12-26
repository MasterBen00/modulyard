import { offlineWork } from '../../core/offlineWork'
import { count, type Scanned, type Work } from './scan'

export interface Line { itemId: string; itemName: string; unitId: string; unitName: string; quantity: string; done: string; lots: string[] }
export interface Place { place: string; item: string; lot: string | null; quantity: string; unit: string }
export interface Doc { id: string; type: 'inventory.receipt' | 'inventory.delivery'; number: string; who: string | null; order: string | null; date: string; mayFinish: boolean; lines: Line[]; places: Place[] }
export interface Phone { docs: Doc[]; codes: { code: string; scanned: Scanned }[] }
export interface Job { type: Doc['type']; finish: boolean; lines: { itemId: string; before: string; done: string; lots: string[] }[] }

const fieldOf = (doc: Doc): Work['field'] => (doc.type === 'inventory.receipt' ? 'received' : 'picked')

export function apply(known: Phone, id: string, job: Job): Phone {
  if (job.finish) return { ...known, docs: known.docs.filter((d) => d.id !== id) }
  return { ...known, docs: known.docs.map((d) => (d.id === id ? { ...d, lines: d.lines.map((l, i) => ({ ...l, done: job.lines[i]!.done, lots: job.lines[i]!.lots })) } : d)) }
}

/**
 * Adds one code to the lines, with what this phone knows. While receiving, a code nobody knows is a new batch or serial number of the item before it.
 * @returns what to say, and the line that changed
 */
export function scan(phone: Phone, doc: Doc, lines: Line[], text: string, item: Scanned | null): { text: string; bad: boolean; line: number | null; item: Scanned | null } {
  const same = (c: { code: string }) => c.code.toLowerCase() === text.toLowerCase()
  let found = phone.codes.find(same)?.scanned
  if (!found && doc.type === 'inventory.receipt' && item && item.tracking !== 'NONE') found = { ...item, kind: 'LOT', lot: text, quantity: '1' }
  if (!found) return { text: `${text} is not on this list.`, bad: true, line: null, item }
  const field = fieldOf(doc)
  const rows = lines.map((l) => ({ itemId: l.itemId, unitId: l.unitId, quantity: l.quantity, lots: [...l.lots], [field]: l.done }))
  const result = count({ type: doc.type, field }, rows, found, null)
  const next = found.kind === 'ITEM' ? found : item
  if (typeof result === 'string') return { text: result, bad: !result.startsWith('Scan the '), line: null, item: next }
  lines[result]!.done = String(rows[result]![field])
  lines[result]!.lots = rows[result]!.lots
  return { text: `${found.itemName}${found.lot ? `, ${found.lot}` : ''}: ${lines[result]!.done}`, bad: false, line: result, item: next }
}

export const warehouse = () => offlineWork<Phone, Job>({
  page: '/warehouse',
  load: '/api/inventory/offline',
  apply,
  send: (id, job, ask) => ask('POST', `/api/inventory/offline/${job.type}/${id}`, { finish: job.finish, lines: job.lines }),
  // Not even an unsent one: a later job starts from what this one left.
  replaces: () => false,
})

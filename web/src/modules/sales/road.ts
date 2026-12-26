import { offlineWork } from '../../core/offlineWork'

export interface Stop { contactId: string; roundId: string; note: string | null }
export interface Customer { id: string; name: string; address: string | null; phone: string | null; last: string | null; usual: { itemId: string; quantity: string; price: string | null }[] }
export interface Item { id: string; name: string; code: string | null; unit: string; price: string | null }
export interface Done { key: string; contactId: string; result: Result; order: string | null }
export interface Phone { company: string; today: string; days: { date: string; stops: Stop[] }[]; customers: Customer[]; items: Item[]; done: Done[] }
export type Result = 'ORDER' | 'NO_ORDER' | 'CLOSED' | 'NOT_THERE'
export interface Made { key: string; contactId: string; roundId: string | null; at: string; result: Result; note: string | null; lines: { itemId: string; quantity: string }[] }

export const results: Record<Result, string> = { ORDER: 'Order', NO_ORDER: 'No order', CLOSED: 'Closed', NOT_THERE: 'Nobody there' }

export const apply = (known: Phone, _: string, made: Made): Phone => (known.done.some((d) => d.key === made.key) ? known : { ...known, done: [...known.done, { key: made.key, contactId: made.contactId, result: made.result, order: null }] })

export const myRoad = () => offlineWork<Phone, Made>({ page: '/sell', load: '/api/sales/phone', apply, send: (_, made, ask) => ask('POST', '/api/sales/phone', made) })

/** Every word must be somewhere in the name or the code. */
export function search(items: Item[], text: string, most = 30): Item[] {
  const words = text.toLowerCase().split(/\s+/).filter(Boolean)
  if (!words.length) return []
  const found: Item[] = []
  for (const i of items) {
    const all = `${i.name} ${i.code ?? ''}`.toLowerCase()
    if (words.every((w) => all.includes(w)) && found.push(i) === most) break
  }
  return found
}

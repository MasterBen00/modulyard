import { get, post, put } from '../api'
import type { RecordNames } from './names'
import type { Filter, One, Rec } from './types'

type Name = keyof RecordNames & string
/** A record whose fields the editor knows. */
export type RecordOf<K extends Name> = Omit<Rec, 'values'> & { values: RecordNames[K] }
type New<K extends Name> = { [F in keyof RecordNames[K]]?: RecordNames[K][F] extends (infer L)[] | null ? (L extends object ? Partial<L>[] : RecordNames[K][F]) : RecordNames[K][F] | number }
type Find<K extends Name> = { search?: string; filters?: (Omit<Filter, 'field'> & { field: keyof RecordNames[K] & string })[]; sort?: string; page?: number; size?: number; archived?: boolean }

/**
 * Reads and changes one kind of record from your own screens, with field names checked by TypeScript.
 *
 *   const open = await records('sales.order').find({ filters: [{ field: 'state', operator: 'is', value: 'CONFIRMED' }] })
 *   open.rows[0].values.promisedOn
 */
export function records<K extends Name>(type: K) {
  const path = `/api/records/${type}`
  return {
    find: (query: Find<K> = {}) => post<{ rows: RecordOf<K>[]; total: number }>(`${path}/find`, query),
    get: (id: string) => get<Omit<One, 'record'> & { record: RecordOf<K> }>(`${path}/${id}`),
    create: (values: New<K>) => post<{ id: string }>(path, values),
    change: (id: string, version: number, values: New<K>) => put(`${path}/${id}`, { version, values }),
    act: (id: string, action: string) => post(`${path}/${id}/actions/${action}`),
  }
}

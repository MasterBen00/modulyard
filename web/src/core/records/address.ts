import type { Filter } from './types'

/** The address of a list that shows only these records. */
export const listWith = (type: string, filters: Filter[]) => ({ path: `/r/${type}`, query: { filters: JSON.stringify(filters) } })

/** Reads the filters back. Anything that is not a list of filters is ignored, as people can type in an address. */
export function filtersFrom(text: unknown): Filter[] | null {
  if (typeof text !== 'string') return null
  try {
    const found: unknown = JSON.parse(text)
    return Array.isArray(found) && found.every((f) => f && typeof f.field === 'string' && typeof f.operator === 'string') ? found : null
  } catch {
    return null
  }
}

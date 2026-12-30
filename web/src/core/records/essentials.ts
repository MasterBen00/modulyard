import { ref } from 'vue'
import type { Row } from './layout'

const KEY = 'all-fields'
const FIRST = 8
/** Somebody who opens the whole form once gets the whole form from then on, on this device. */
export const allFields = ref(read())
function read() { try { return localStorage.getItem(KEY) === 'yes' } catch { return false } }
export function showAllFields(all: boolean) {
  allFields.value = all
  try { localStorage.setItem(KEY, all ? 'yes' : 'no') } catch { /* Only this page then. */ }
}

/** The rows of a long, new form that can wait: not among the first, not required, no lines, and nothing in them yet. */
export function canWait(rows: Row[], needed: (field: string) => boolean): Set<string> {
  const wait = rows.slice(FIRST).filter((r) => r.field && !r.field.required && r.field.kind !== 'LINES' && !needed(r.field.name)).map((r) => r.key)
  // Hiding two or three fields only adds a click.
  return new Set(wait.length < 4 ? [] : wait)
}

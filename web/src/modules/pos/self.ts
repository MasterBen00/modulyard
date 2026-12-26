import { ref } from 'vue'
import * as money from './money'
import type { Item, Line } from './types'

// Self checkout is a way to use one device, so what it needs is kept on that device.

const KEY = 'till-self'
interface Kept { on: boolean; /** Categories that a member of staff has to look at first. */ staff: string[] }
function read(): Kept {
  try { return { on: false, staff: [], ...(JSON.parse(localStorage.getItem(KEY) ?? '{}') as Partial<Kept>) } } catch { return { on: false, staff: [] } }
}
/** Survives a reload, so nobody gets to the till by loading the page again. */
export const self = ref(read())
export function setSelf(next: Partial<Kept>) {
  self.value = { ...self.value, ...next }
  localStorage.setItem(KEY, JSON.stringify(self.value))
}

/** Why customers cannot add this alone, or null. 'look' means that a PIN is enough. */
export function needsStaff(item: Item, priced: boolean, weighed: boolean, giftItem: string | null, staff: string[]): 'look' | 'till' | null {
  if (item.id === giftItem || item.tracking || !priced || weighed) return 'till'
  return item.category && staff.includes(item.category) ? 'look' : null
}

/** What a gift card pays, and what is left to pay with a card. */
export function withGift(total: string, balance: string) {
  const amount = money.lower(total, balance)
  return { amount, left: money.subtract(total, amount) }
}

export const pieces = (lines: Line[]) => lines.reduce((n, l) => n + (l.decimals ? 1 : Number(l.quantity)), 0)

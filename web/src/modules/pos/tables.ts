import { ref } from 'vue'
import { Problem } from '../../core/api'
import { newBill } from './bill'
import * as money from './money'
import { add, ask, bill, cashierId, clearBill, held, itemOf, saveBill, shift, start } from './till'
import type { Bill, Line } from './types'

// Orders of guests who still eat are kept by the server, so every device in the room sees them.

export interface Table { id: string; name: string; area: string | null; seats: number | null; shape: 'SQUARE' | 'ROUND' | 'LONG'; left: string | null; top: string | null }
/** How big a table is drawn. */
export const shapes: Record<Table['shape'], string> = { SQUARE: 'size-24 rounded-xl', ROUND: 'size-24 rounded-full', LONG: 'h-24 w-40 rounded-xl' }
export interface GuestLine { key: string; itemId: string; name: string; quantity: string; sent: string; course: number | null; guest: number | null; note: string | null; line: Line }
export interface GuestOrder { id: string; tableId: string | null; name: string; guests: number; version: number; note: string | null; openedBy: string; openedAt: string; cooking: number; ready: number; lines: GuestLine[] }
export const room = ref<{ tables: Table[]; orders: GuestOrder[] } | null>(null)

/** Whether the till shows the room instead of the items. */
export const roomOpen = ref(false)

export const loadRoom = async () => { room.value = await ask('GET', '/api/pos/tables') }

function toBill(o: GuestOrder): Bill {
  return {
    ...newBill(start.value!.settings.taxIncluded), note: o.note ?? '', order: { id: o.id, version: o.version, name: o.name, guests: o.guests },
    lines: o.lines.map((l) => ({ ...l.line, id: l.key, quantity: money.short(l.quantity), sent: l.sent, course: l.course, guest: l.guest, note: l.note })),
  }
}
export async function openOrder(o: GuestOrder) {
  if (bill.value.lines.length && !bill.value.order) held.value.push({ ...bill.value, heldAt: new Date().toISOString(), name: bill.value.customer?.name ?? '' })
  bill.value = toBill(o)
  await saveBill()
}
export const openTable = async (at: { tableId?: string; name?: string }, guests: number) => openOrder(await ask<GuestOrder>('POST', '/api/pos/orders', { ...at, guests, cashierId: cashierId.value }))
export const reopen = async (id: string) => openOrder(await ask<GuestOrder>('GET', `/api/pos/orders/${id}`))

/** How many pieces the kitchen has not heard of. */
export const unsent = (b: Bill) => b.lines.filter((l) => money.compare(l.quantity, l.sent ?? '0') !== 0)

/** Keeps the order on the server. @param send null: only keep it. 0: tell the kitchen everything new. Another number: that course */
export async function saveOrder(send: number | null = null) {
  const b = bill.value
  if (!b.order || b.order.part) return
  try {
    const saved = await ask<GuestOrder>('PUT', `/api/pos/orders/${b.order.id}`, {
      version: b.order.version, guests: b.order.guests, note: b.note, send,
      lines: b.lines.map((l) => ({ key: l.id, itemId: l.itemId, name: l.name, quantity: l.quantity, course: l.course ?? null, guest: l.guest ?? null, note: l.note, line: l })),
    })
    // Only what the server decides, so that something added in the meantime stays.
    b.order.version = saved.version
    for (const l of saved.lines) {
      const mine = b.lines.find((x) => x.id === l.key)
      if (mine) mine.sent = l.sent
    }
    await saveBill()
  } catch (error) {
    if (error instanceof Problem && error.status === 409) {
      try { await reopen(b.order.id) } catch { await clearBill() }
    }
    throw error
  }
}
export async function leaveTable() {
  await saveOrder()
  await clearBill()
  roomOpen.value = true
}
export async function moveTo(tableId: string) {
  await saveOrder()
  await openOrder(await ask<GuestOrder>('POST', `/api/pos/orders/${bill.value.order!.id}/move`, { version: bill.value.order!.version, tableId }))
}
export async function clearTable() {
  const b = bill.value
  await ask('POST', `/api/pos/orders/${b.order!.id}/clear`, { version: b.order!.version, cashierId: cashierId.value, shiftId: shift.value!.id, approvalId: b.approvalId })
  await clearBill()
  roomOpen.value = true
}
export const served = (id: string) => ask('POST', `/api/pos/orders/${id}/served`)

// ---- what guests ask for with their own phone

export interface GuestAsk { id: string; tableId: string; table: string; kind: 'ORDER' | 'HELP' | 'BILL'; dishes: { item: string; name: string; quantity: number; note: string | null }[]; note: string | null; at: string }
export const asks = ref<GuestAsk[]>([])
export const loadAsks = async () => { if (start.value?.settings.menu === 'ORDER') asks.value = await ask('GET', '/api/pos/asks') }
export const answerAsk = async (a: GuestAsk, take: boolean) => { try { await ask('POST', `/api/pos/asks/${a.id}`, { take }) } finally { await loadAsks().catch(() => {}) } }
/** Puts the dishes on the bill of the table. The staff look at it and send it to the kitchen. @returns what this till does not know */
export async function takeAsk(a: GuestAsk): Promise<string[]> {
  await openTable({ tableId: a.tableId }, 1)
  await answerAsk(a, true)
  const missing: string[] = []
  for (const d of a.dishes) {
    const item = itemOf(d.item)
    if (!item) { missing.push(`${d.quantity} × ${d.name}`); continue }
    const line = await add(item, item.units[0]!, String(d.quantity))
    if (d.note) line.note = line.note ? `${line.note}, ${d.note}` : d.note
  }
  if (a.note) bill.value.note = [bill.value.note, a.note].filter(Boolean).join(', ')
  await saveOrder()
  return missing
}

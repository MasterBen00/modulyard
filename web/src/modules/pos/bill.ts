import * as money from './money'
import { newKey } from './store'
import type { Bill, Coupon, Item, Line, SavedReceipt, Unit } from './types'

export const newBill = (included: boolean): Bill => ({ key: newKey(), lines: [], customer: null, note: '', included, approvalId: null })

/** The price of one unit for somebody we do not know, or null. The same steps as the server's Prices.find. */
export function priceOf(item: Item, unit: Unit, quantity: string, decimals: number): string | null {
  const own = money.multiply(quantity, unit.quantity)
  let hit = null as Item['prices'][number] | null
  for (const p of item.prices) if (money.compare(p.from, own) <= 0) hit = p
  if (!hit?.list && unit.price !== null) return unit.price
  if (!hit) return null
  return money.compare(unit.quantity, 1) === 0 ? hit.price : money.round(money.multiply(hit.price, unit.quantity), decimals)
}

/** Nobody can guess it, and it is easy to read out: no 0, O, 1, I or L. */
export function newCard(): string {
  const letters = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789'
  // 248 is the last multiple of 31 in a byte, so that each letter is as likely as the others.
  const picked: string[] = []
  while (picked.length < 12) for (const n of crypto.getRandomValues(new Uint8Array(24))) if (n < 248 && picked.length < 12) picked.push(letters[n % 31]!)
  return picked.join('').replace(/(.{4})(?=.)/g, '$1-')
}

/** What the customer pays less in all, in percent. A code comes on top of what the cashier gave. */
export function discountOf(line: Line, coupon: Coupon | null | undefined): string | null {
  if (!coupon || line.returnsLine || line.card) return line.discount
  return money.short(money.subtract(100, money.multiply(money.multiply(money.subtract(100, line.discount ?? 0), money.subtract(100, coupon.percent)), '0.01')))
}

/** Why this code cannot be used for this bill, or ''. The server looks at it again. */
export function couponProblem(bill: Bill, coupon: Coupon, today: string): string {
  if (coupon.startsOn && coupon.startsOn > today) return 'This code cannot be used yet.'
  if (coupon.endsOn && coupon.endsOn < today) return 'This code is not valid any more.'
  const goods = money.add('0', ...bill.lines.filter((l) => !l.returnsLine && !l.card).map((l) => money.multiply(l.price, l.quantity)))
  return coupon.minimum && money.compare(goods, coupon.minimum) < 0 ? 'The goods cost too little for this code.' : ''
}

/** Adds an item, or more of it when the same is on the bill already. @returns the line */
export function addItem(bill: Bill, item: Item, unit: Unit, quantity: string, decimals: number, gift = false): Line {
  const card = gift ? newCard() : null
  const same = gift ? undefined : bill.lines.find((l) => l.itemId === item.id && l.unitId === unit.id && !l.returnsLine && !l.own && !l.discount && !l.note && !l.course && !l.guest && !(item.tracking === 'BATCH' && l.lots?.length))
  if (same) {
    setQuantity(same, money.add(same.quantity, quantity), item, decimals, !!bill.customer)
    return same
  }
  const price = gift ? null : priceOf(item, unit, quantity, decimals)
  bill.lines.push({
    id: newKey(), itemId: item.id, name: card ? `${item.name} ${card}` : item.name, unitId: unit.id, symbol: unit.symbol, decimals: unit.decimals, quantity: gift ? '1' : money.short(quantity), price: price ?? '0', list: price, own: price === null, discount: null,
    taxGroupId: item.taxGroupId, taxPercent: item.taxPercent, note: null, returnsLine: null, most: null, damaged: false, card,
  })
  return bill.lines[bill.lines.length - 1]!
}

/** @param known a customer is chosen, so the server knows the price and we keep the one we have */
export function setQuantity(line: Line, quantity: string, item: Item | undefined, decimals: number, known: boolean) {
  line.quantity = money.short(quantity)
  const unit = item?.units.find((u) => u.id === line.unitId)
  if (line.own || line.returnsLine || known || !item || !unit) return
  const price = priceOf(item, unit, quantity, decimals)
  if (price !== null) line.price = line.list = price
}

export function takeBack(bill: Bill, receipt: SavedReceipt, chosen: { id: string; quantity: string; damaged: boolean }[]) {
  bill.included = receipt.taxIncluded
  for (const c of chosen) {
    const from = receipt.lines.find((l) => l.id === c.id)!
    bill.lines.push({
      id: newKey(), itemId: from.itemId, name: from.description, unitId: from.unitId ?? '', symbol: '', decimals: 6, quantity: money.negate(c.quantity), price: from.price, list: null, own: false, discount: from.discount,
      taxGroupId: from.taxGroupId, taxPercent: from.taxPercent, note: null, returnsLine: from.id, most: from.left, damaged: c.damaged, soldLots: from.lots, crossStore: receipt.crossStore,
      // Everything comes back, so there is nothing to choose.
      lots: (from.lots?.length ?? 0) === 1 || !money.compare(c.quantity, from.left) ? (from.lots ?? []) : [],
    })
  }
}

export interface Totals { lines: money.Sums[]; net: string; tax: string; rounding: string; total: string }
export function totals(bill: Bill, decimals: number, roundTo: string | null): Totals {
  const lines = bill.lines.map((l) => money.line(l.quantity, l.price, discountOf(l, bill.coupon), l.taxPercent, bill.included, decimals))
  const net = money.add('0', ...lines.map((l) => l.net))
  const tax = money.add('0', ...lines.map((l) => l.tax))
  const rounding = money.rounding(money.add(net, tax), roundTo)
  return { lines, net, tax, rounding, total: money.round(money.add(net, tax, rounding), decimals) }
}

export const terms = (l: Pick<Line, 'quantity' | 'price' | 'discount'>) => [l.quantity, l.price, l.discount ?? 0].map((n) => money.short(n)).join('|')

/** Whether a manager has to approve this bill when the cashier is none. */
export function needsManager(bill: Bill, maxDiscount: string, returnsByManagers: boolean): boolean {
  return bill.lines.some((l) => {
    if (l.returnsLine) return returnsByManagers
    if (l.list === null || l.agreed === terms(l)) return false
    const charged = money.multiply(l.price, money.subtract(100, l.discount ?? 0))
    return money.compare(charged, money.multiply(l.list, money.subtract(100, maxDiscount))) < 0
  })
}

/** Moves some of each line to a bill of its own. @returns the new bill */
export function split(bill: Bill, moved: Record<string, string>): Bill {
  const next: Bill = { ...newBill(bill.included), customer: bill.customer, assortmentId: bill.assortmentId, ...(bill.order ? { order: { ...bill.order, part: true } } : {}) }
  for (const l of [...bill.lines]) {
    const part = moved[l.id]
    if (!part || money.compare(part, 0) <= 0) continue
    next.lines.push({ ...l, id: newKey(), quantity: money.short(part), ...(bill.order ? { tableLine: l.tableLine ?? l.id } : {}) })
    l.quantity = money.short(money.subtract(l.quantity, part))
    if (money.compare(l.quantity, 0) <= 0) bill.lines.splice(bill.lines.indexOf(l), 1)
  }
  return next
}

export type Found = { item: Item; unit: Unit; quantity: string } | null
/** @param prefix the first two digits of labels from a shop scale, then five for the item's code and five for grams */
export function findCode(items: Item[], text: string, prefix: string | null): Found {
  const code = text.trim()
  const lower = code.toLowerCase()
  for (const item of items) {
    const hit = item.barcodes.find((b) => b.code === code)
    const unit = hit && item.units.find((u) => u.id === hit.unitId)
    if (unit) return { item, unit, quantity: '1' }
  }
  if (prefix && code.length === 13 && code.startsWith(prefix) && checked(code)) {
    const number = code.slice(2, 7)
    const item = items.find((i) => i.code === number || i.code === number.replace(/^0+/, ''))
    if (item && !money.isZero(code.slice(7, 12))) return { item, unit: item.units[0]!, quantity: money.short(money.multiply(code.slice(7, 12), '0.001')) }
  }
  const item = items.find((i) => i.code?.toLowerCase() === lower)
  return item ? { item, unit: item.units[0]!, quantity: '1' } : null
}
/** The last digit of a 13-digit barcode follows from the others. */
export function checked(code: string): boolean {
  if (!/^\d{13}$/.test(code)) return false
  const sum = [...code.slice(0, 12)].reduce((s, d, i) => s + Number(d) * (i % 2 ? 3 : 1), 0)
  return (10 - (sum % 10)) % 10 === Number(code[12])
}

/** Every word has to be in the name, the code or the category. Names that start with it come first. */
export function search(items: Item[], text: string, most = 60): Item[] {
  const words = text.toLowerCase().split(/\s+/).filter(Boolean)
  if (!words.length) return []
  const hits = items.filter((i) => {
    const all = `${i.name} ${i.code ?? ''} ${i.category ?? ''}`.toLowerCase()
    return words.every((w) => all.includes(w))
  })
  return hits.sort((a, b) => Number(b.name.toLowerCase().startsWith(words[0]!)) - Number(a.name.toLowerCase().startsWith(words[0]!)) || a.name.localeCompare(b.name)).slice(0, most)
}

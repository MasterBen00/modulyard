import { computed, ref, shallowRef, toRaw } from 'vue'
import { call, Problem, unreachable } from '../../core/api'
import { formatMoney, today } from '../../core/format'
import { keepSession, me } from '../../core/session'
import { toast } from '../../core/ui/toast'
import { addItem, couponProblem, discountOf, needsManager, newBill, setQuantity, totals, terms } from './bill'
import { lineNote } from './lots'
import * as money from './money'
import { atShop, itemsOn } from './shop'
import { newKey, Store } from './store'
import type { Assortment, Bill, Customer, Item, Line, Payment, Receipt, SavedReceipt, Shift, ShiftSums, Start, Unit, Waiting, Layaway } from './types'

// One till per page. Everything here survives a reload, a closed browser and a lost connection.

/** 'other' means that another tab of this browser has the till. */
export const phase = ref<'loading' | 'other' | 'empty' | 'closed' | 'open'>('loading')
export const start = shallowRef<Start | null>(null)
export const shift = ref<Shift | null>(null)
/** @param later the items with the prices of the next change, which count from that day on, with or without a connection */
interface ItemSnapshot { tillId: string | null; items: Item[]; at: string | null; assortment: Assortment | null; later?: { from: string; items: Item[] } | null }
const itemSnapshot = shallowRef<ItemSnapshot | null>(null)
const currentItems = computed(() => itemSnapshot.value?.tillId === (shift.value?.tillId ?? null) ? itemSnapshot.value : null)
const day = ref(today())
export const items = computed(() => itemsOn(currentItems.value, day.value))
export const itemsAt = computed(() => currentItems.value?.at ?? null)
export const itemsAssortment = computed(() => currentItems.value?.assortment ?? null)
export const cashierId = ref('')
export const bill = ref<Bill>(newBill(true))
export const held = ref<Bill[]>([])
export const waiting = ref<Waiting[]>([])
export const recent = ref<Receipt[]>([])
export const online = ref(true)
export const signedOut = ref(false)
export const readyOffline = ref(false)
export const loadingItems = ref(false)

let store: Store
let sequence = 1
let device = ''

export const decimals = computed(() => start.value?.company.decimals ?? 2)
export const till = computed(() => start.value?.tills.find((t) => t.id === shift.value?.tillId) ?? null)
export const cashier = computed(() => start.value?.cashiers.find((c) => c.id === cashierId.value) ?? null)
export const sums = computed(() => totals(bill.value, decimals.value, start.value?.roundTo ?? null))
export const askManager = computed(() => !!start.value && !bill.value.approvalId && (bill.value.lines.some((line) => line.crossStore)
  || (!cashier.value?.manager && needsManager(bill.value, start.value.settings.maxDiscount, start.value.settings.returnsByManagers))))
/** Sales that the server refused stay here until somebody looked at them. */
export const troubled = computed(() => waiting.value.filter((w) => w.problem).length)
export const amount = (value: string) => formatMoney(value)
const byId = computed(() => new Map(items.value.map((i) => [i.id, i])))
export const itemOf = (id: string) => byId.value.get(id)

/** Asks the server, and notices whether it can be reached. */
export async function ask<T = void>(method: string, path: string, body?: unknown, patience = 15): Promise<T> {
  try {
    const answer = await call<T>(method, path, body, { stay: true, patience })
    online.value = true
    signedOut.value = false
    return answer
  } catch (error) {
    if (unreachable(error)) online.value = false
    else online.value = true
    if (error instanceof Problem && error.status === 401) signedOut.value = true
    throw error
  }
}

export async function openPage() {
  const company = me.value!.companyId!
  if (navigator.locks && !(await onlyTab(company))) {
    phase.value = 'other'
    return
  }
  store = await Store.open(company)
  // Asks the browser not to throw our data away when the disk is full.
  void navigator.storage?.persist?.()
  device = (await store.get<string>('device')) ?? newKey()
  start.value = (await store.get<Start>('start')) ?? null
  shift.value = (await store.get<Shift>('shift')) ?? null
  itemSnapshot.value = (await store.get<ItemSnapshot>('itemSnapshot')) ?? {
    tillId: shift.value?.tillId ?? null,
    items: (await store.get<Item[]>('items')) ?? [],
    at: (await store.get<string>('itemsAt')) ?? null,
    assortment: (await store.get<Assortment>('itemsAssortment')) ?? null,
  }
  sequence = (await store.get<number>('sequence')) ?? 1
  cashierId.value = (await store.get<string>('cashier')) ?? ''
  held.value = (await store.get<Bill[]>('held')) ?? []
  recent.value = (await store.get<Receipt[]>('recent')) ?? []
  waiting.value = await store.waiting()
  // A reload while a sale was being sent: we do not know whether it arrived. Sending it again is safe.
  for (const w of waiting.value) if (w.body.offline === false) { w.body.offline = true; await store.change(toRaw(w)) }
  const open = await store.get<Bill>('bill')
  if (open) bill.value = waiting.value.some((entry) => entry.path === '/api/pos/sales' && entry.body.key === open.key)
    ? newBill(start.value?.settings.taxIncluded ?? open.included) : open
  await store.set({ device })
  await refresh()
  if (!shift.value && start.value) phase.value = ready() ? 'closed' : 'empty'
  setInterval(() => { day.value = today(); void sync() }, 20_000)
  setInterval(() => void refresh(), 15 * 60_000)
  addEventListener('online', () => void refresh())
  addEventListener('offline', () => (online.value = false))
  void sync()
}
const ready = () => !!start.value?.booksReady && !!start.value.tills.length && start.value.cashiers.some((c) => c.ready) && !!start.value.methods.length

function onlyTab(company: string): Promise<boolean> {
  return new Promise((done) => void navigator.locks.request(`till-${company}`, { ifAvailable: true }, (lock) => {
    done(!!lock)
    return lock ? new Promise(() => {}) : undefined
  }))
}

/** Gets settings and items again. Without a connection the till goes on with what it has. */
export async function refresh() {
  try {
    const next = await ask<Start>('GET', '/api/pos/start')
    keepSession('/till')
    const mine = next.tills.map((t) => t.shift).find((s) => s?.device === device) ?? null
    if (mine) {
      sequence = shift.value?.id === mine.id ? Math.max(sequence, mine.next) : mine.next
      shift.value = mine
      if (!cashierId.value) cashierId.value = mine.cashierId
    } else if (shift.value) {
      // A manager closed it from somewhere else.
      toast(`Shift ${shift.value.name} was closed.`, true)
      shift.value = null
    }
    start.value = atShop(next, shift.value?.tillId)
    if (!bill.value.lines.length) bill.value.included = next.settings.taxIncluded
    await store.set({ start: start.value, shift: shift.value, sequence, cashier: cashierId.value })
    phase.value = shift.value ? 'open' : ready() ? 'closed' : 'empty'
    await loadItems()
    void sync()
  } catch (error) {
    if (shift.value) phase.value = 'open'
    else if (!start.value) throw error
  }
}

/** @param on a day to come, or nothing for today */
async function itemsFor(tillId?: string, on?: string) {
  const all: Item[] = []
  const mine = `${tillId ? `till=${tillId}&` : ''}${on ? `on=${on}&` : ''}`
  let assortment: Assortment | null = null
  let changes: string | null = null
  for (let next: string | null = null, first = true; first || next; first = false) {
    const page: { items: Item[]; next: string | null; assortment: Assortment | null; changes: string | null } = await ask('GET', `/api/pos/items?${mine}${next ? `after=${next}` : ''}`, undefined, 60)
    if (!first && assortment?.id !== page.assortment?.id) throw new Error('The assortment changed while loading. Get the items again.')
    if (first) changes = page.changes
    assortment = page.assortment
    all.push(...page.items)
    next = page.next
  }
  return { all, assortment, changes }
}

let askAgain = false
export async function loadItems() {
  // Another till was opened meanwhile, and it can have other prices.
  if (loadingItems.value) return void (askAgain = true)
  loadingItems.value = true
  try {
    const tillId = shift.value?.tillId
    const { all, assortment, changes } = await itemsFor(tillId)
    const later = changes ? { from: changes, items: (await itemsFor(tillId, changes)).all } : null
    if (tillId === shift.value?.tillId) {
      const snapshot = { tillId: tillId ?? null, items: all, at: new Date().toISOString(), assortment, later }
      await store.set({ itemSnapshot: snapshot })
      itemSnapshot.value = snapshot
    }
  } finally {
    loadingItems.value = false
  }
  if (askAgain) {
    askAgain = false
    await loadItems()
  }
}

// ---- the bill

export const saveBill = () => store.set({ bill: bill.value, held: held.value })

export async function add(item: Item, unit: Unit = item.units[0]!, quantity = '1'): Promise<Line> {
  bill.value.approvalId = null
  if (!bill.value.lines.some((line) => !line.returnsLine)) bill.value.assortmentId = itemsAssortment.value?.id ?? null
  const line = addItem(bill.value, item, unit, quantity, decimals.value, item.id === start.value?.settings.giftItemId)
  if (bill.value.customer) await priceFor(bill.value)
  await saveBill()
  return line
}
/** Uses a discount code for the whole bill. @returns what is wrong with it, or '' */
export async function useCoupon(code: string | null): Promise<string> {
  const wanted = code?.trim().toUpperCase()
  const found = wanted ? start.value!.coupons.find((c) => c.code === wanted) : null
  if (wanted && !found) return 'There is no such code.'
  const problem = found ? couponProblem(bill.value, found, today()) : ''
  if (!problem) {
    bill.value.coupon = found
    await saveBill()
  }
  return problem
}
export async function change(line: Line, quantity: string) {
  // A manager approved the bill as it was.
  bill.value.approvalId = null
  setQuantity(line, quantity, itemOf(line.itemId), decimals.value, !!bill.value.customer)
  if (bill.value.customer) await priceFor(bill.value)
  await saveBill()
}
export async function removeLine(line: Line) {
  bill.value.approvalId = null
  bill.value.lines = bill.value.lines.filter((l) => l.id !== line.id)
  if (!bill.value.lines.some((l) => l.returnsLine)) bill.value.included = start.value!.settings.taxIncluded
  await saveBill()
}
export async function setCustomer(customer: Customer | null) {
  if (bill.value.layaway) throw new Error('These goods wait for this customer. Clear the bill first.')
  bill.value.customer = customer
  if (customer) await priceFor(bill.value)
  else for (const l of bill.value.lines) setQuantity(l, l.quantity, itemOf(l.itemId), decimals.value, false)
  await saveBill()
}
/** Prices agreed with a customer are known only to the server. Without it, the usual ones stay. */
async function priceFor(target: Bill) {
  const lines = target.lines.filter((l) => !l.own && !l.returnsLine)
  if (!lines.length) return
  const asked = lines.map((l) => l.quantity)
  try {
    const prices = await ask<(string | null)[]>('POST', '/api/pos/prices', { contactId: target.customer!.id, tillId: shift.value?.tillId ?? null, lines: lines.map((l) => ({ itemId: l.itemId, unitId: l.unitId, quantity: l.quantity })) }, 6)
    // A line that changed in the meantime gets the answer to its own question.
    lines.forEach((l, i) => { if (prices[i] != null && l.quantity === asked[i] && !l.own) l.price = l.list = prices[i]! })
  } catch { /* the usual prices are fine */ }
}
export function clearBill() {
  bill.value = newBill(start.value!.settings.taxIncluded)
  return saveBill()
}
export async function hold(name: string) {
  held.value.push({ ...bill.value, heldAt: new Date().toISOString(), name })
  await clearBill()
}
export async function recall(chosen: Bill) {
  held.value = held.value.filter((b) => b.key !== chosen.key)
  if (bill.value.lines.length) held.value.push({ ...bill.value, heldAt: new Date().toISOString(), name: bill.value.customer?.name ?? '' })
  bill.value = { ...chosen, heldAt: undefined }
  await saveBill()
}
export async function dropHeld(chosen: Bill) {
  held.value = held.value.filter((b) => b.key !== chosen.key)
  await saveBill()
}

// ---- goods kept for a customer

export async function putAside(keepUntil: string, methodId: string, deposit: string, reference: string, key: string): Promise<Layaway> {
  const b = bill.value
  const done = await ask<Layaway>('POST', '/api/pos/layaways', {
    key, shiftId: shift.value!.id, cashierId: cashierId.value, contactId: b.customer!.id, approvalId: b.approvalId, keepUntil, note: b.note || null,
    lines: b.lines.map((l) => ({ itemId: l.itemId, unitId: l.unitId || null, description: l.name, quantity: l.quantity, price: l.price, listPrice: l.list, discount: l.discount, note: l.note })),
    deposit: money.isZero(deposit) ? null : { methodId, amount: deposit, reference: reference || null },
  })
  await clearBill()
  return done
}
/** Puts the goods on the bill at the price that was agreed. What was paid is there as store credit. */
export async function collect(from: Layaway) {
  const customer = await ask<Customer>('GET', `/api/pos/customers/${from.contactId}`)
  if (bill.value.lines.length) await hold(bill.value.customer?.name ?? '')
  const next = newBill(start.value!.settings.taxIncluded)
  next.customer = { ...customer, credit: money.add(customer.credit, from.paid) }
  next.layaway = { id: from.id, number: from.number, paid: from.paid }
  next.lines = from.lines.map((l) => {
    const item = itemOf(l.itemId)
    const unit = item?.units.find((u) => u.id === l.unitId)
    return { id: newKey(), itemId: l.itemId, name: l.description, unitId: l.unitId, symbol: unit?.symbol ?? '', decimals: unit?.decimals ?? 6, quantity: money.short(l.quantity), price: l.price, list: l.listPrice, own: true, discount: l.discount,
      taxGroupId: item?.taxGroupId ?? null, taxPercent: item?.taxPercent ?? null, note: l.note, returnsLine: null, most: null, damaged: false, agreed: terms(l) }
  })
  bill.value = next
  await saveBill()
}
export const layawayStep = (id: string, what: 'deposits' | 'cancel', body: object) => ask<Layaway>('POST', `/api/pos/layaways/${id}/${what}`, { shiftId: shift.value!.id, cashierId: cashierId.value, ...body })

// ---- finishing a sale

/**
 * Saves the sale on this device first, then tells the server. When the server says no, nothing was sold and the bill stays.
 * When nobody answers, the sale counts and is sent later.
 */
export async function finish(payments: Payment[], tip: string | null = null): Promise<Receipt> {
  finishing = true
  try {
    await syncing
    return await saveSale(payments, tip)
  } finally {
    finishing = false
    if (online.value) void sync()
  }
}

async function saveSale(payments: Payment[], tip: string | null): Promise<Receipt> {
  const b = bill.value
  const s = sums.value
  const settings = start.value!
  const nextBill = newBill(settings.settings.taxIncluded)
  const number = `${shift.value!.name}-${String(sequence).padStart(4, '0')}`
  const soldAt = new Date().toISOString()
  const receipt: Receipt = {
    id: null, number, soldAt, cashier: cashier.value?.name ?? '', customer: b.customer?.name ?? null, email: b.customer?.email ?? null, included: b.included,
    lines: b.lines.map((l, i) => ({ description: l.name, quantity: l.quantity, symbol: l.symbol, price: l.price, discount: discountOf(l, b.coupon), amount: s.lines[i]!.shown, note: lineNote(l) })),
    tax: s.tax, rounding: s.rounding, total: s.total, tip, payments: payments.map(({ name, amount: a, received, reference }) => ({ name, amount: a, received, reference })),
  }
  const entry: Waiting = {
    path: '/api/pos/sales', title: `Receipt ${number}`, problem: null,
    crossStore: b.lines.some((line) => line.crossStore),
    body: {
      key: b.key, shiftId: shift.value!.id, sequence, cashierId: cashierId.value, contactId: b.customer?.id ?? null, soldAt, offline: false, approvalId: b.approvalId, note: b.note || null, taxIncluded: b.included, roundTo: settings.roundTo,
      lines: b.lines.map((l) => ({
        itemId: l.itemId, unitId: l.unitId || null, description: l.name, quantity: l.quantity, price: l.price, listPrice: l.list, discount: discountOf(l, b.coupon), cardCode: l.card ?? null, tableLine: b.order ? (l.tableLine ?? l.id) : null, taxGroupId: l.taxGroupId, taxPercent: l.taxPercent, note: l.note, returnsLine: l.returnsLine, damaged: l.damaged, lots: l.lots ?? [],
      })),
      payments: payments.map((p) => ({ methodId: p.methodId, amount: p.amount, received: p.received, reference: p.reference })), total: s.total, coupon: b.coupon?.code ?? null, tip, guestOrderId: b.order?.id ?? null, layawayId: b.layaway?.id ?? null,
      assortmentId: b.assortmentId,
    },
  }
  const nextRecent = [receipt, ...recent.value].slice(0, 30)
  entry.at = await store.keep(entry, { sequence: sequence + 1, bill: nextBill, recent: nextRecent })
  const known = online.value && !signedOut.value
  if (known) {
    try {
      receipt.id = (await ask<{ id: string }>('POST', entry.path, entry.body, 10)).id
    } catch (error) {
      if (error instanceof Problem && error.status >= 400 && error.status < 500 && error.status !== 401 && error.status !== 429) {
        // The number was not used, so the next sale gets it.
        if (entry.crossStore && error.status === 403) b.approvalId = null
        await store.sent(entry.at, { sequence, bill: b, recent: recent.value })
        throw error
      }
    }
  }
  sequence++
  recent.value = nextRecent
  bill.value = nextBill
  if (receipt.id) await store.sent(entry.at, { recent: recent.value })
  else {
    entry.body.offline = true
    await store.change(entry)
    waiting.value.push(entry)
  }
  return receipt
}

export async function moveCash(reasonId: string, title: string, value: string, note: string) {
  const entry: Waiting = { path: '/api/pos/cash', title, problem: null, body: { key: newKey(), shiftId: shift.value!.id, cashierId: cashierId.value, reasonId, amount: value, movedAt: new Date().toISOString(), note: note || null } }
  entry.at = await store.keep(entry, {})
  waiting.value.push(entry)
  await sync()
  const left = waiting.value.find((w) => w.at === entry.at)
  if (left?.problem) {
    const problem = left.problem
    await drop(left)
    throw new Error(problem)
  }
}
async function drop(entry: Waiting) {
  await store.sent(entry.at!)
  waiting.value = waiting.value.filter((w) => w.at !== entry.at)
}

let syncing: Promise<void> | null = null
let finishing = false
/** Sends what waits, oldest first. One at a time, as the server keeps them in order. */
export function sync(): Promise<void> {
  if (finishing) return Promise.resolve()
  return (syncing ??= send().finally(() => (syncing = null)))
}
export async function retryWaiting(at?: number) {
  while (syncing) await syncing
  return (syncing = send({ at }).finally(() => (syncing = null)))
}
export async function approveWaiting(entry: Waiting, managerId: string, pin: string) {
  if (!entry.crossStore || !waiting.value.some((candidate) => candidate.at === entry.at)) return
  const approved = await ask<{ id: string }>('POST', '/api/pos/approvals', { shiftId: entry.body.shiftId, managerId, pin })
  if (!waiting.value.some((candidate) => candidate.at === entry.at)) return
  await store.change({ ...entry, body: { ...entry.body, approvalId: approved.id } })
  entry.body.approvalId = approved.id
  await retryWaiting(entry.at)
}
async function send(retry?: { at?: number }) {
  for (const entry of [...waiting.value]) {
    if (retry?.at !== undefined && entry.at !== retry.at) continue
    if (!retry && entry.problem) continue
    try {
      const saved = await ask<{ id: string }>('POST', entry.path, entry.body, 20)
      if (entry.path === '/api/pos/sales') {
        const receipt = recent.value.find((r) => entry.title === `Receipt ${r.number}`)
        if (receipt) receipt.id = saved.id
      }
      await store.sent(entry.at!, { recent: recent.value })
      waiting.value = waiting.value.filter((w) => w.at !== entry.at)
    } catch (error) {
      if (unreachable(error) || (error instanceof Problem && (error.status === 401 || error.status === 429))) return
      // It stays, and is tried again. Somebody has to see why the server does not take it.
      const problem = error instanceof Error ? error.message : 'Something went wrong.'
      const here = waiting.value.find((w) => w.at === entry.at)
      const status = error instanceof Problem ? error.status : undefined
      if (here && (here.problem !== problem || here.rejectedStatus !== status)) {
        here.problem = problem
        here.rejectedStatus = status
        await store.change(toRaw(here))
      }
    }
  }
}

// ---- shifts

export async function openShift(tillId: string, who: string, pin: string, opening: string) {
  await ask('POST', '/api/pos/shifts', { tillId, device, cashierId: who, pin, opening })
  shift.value = null
  sequence = 1
  cashierId.value = who
  await refresh()
}
export async function closeShift(who: string, pin: string, counted: string, counts: { methodId: string; counted: string }[], note: string): Promise<ShiftSums> {
  await sync()
  const done = await ask<ShiftSums>('POST', `/api/pos/shifts/${shift.value!.id}/close`, { device, cashierId: who, pin, counted, counts, note })
  shift.value = null
  cashierId.value = ''
  await store.set({ shift: null, cashier: '', sequence: 1 })
  return done
}
export async function switchCashier(who: string, pin: string) {
  await ask('POST', '/api/pos/pin', { cashierId: who, pin })
  cashierId.value = who
  await store.set({ cashier: who })
}
export async function approve(managerId: string, pin: string) {
  bill.value.approvalId = (await ask<{ id: string }>('POST', '/api/pos/approvals', { shiftId: shift.value!.id, managerId, pin })).id
  await saveBill()
}

// ---- receipts

export const findReceipt = (number: string) => {
  const params = new URLSearchParams({ number })
  if (shift.value) params.set('tillId', shift.value.tillId)
  return ask<SavedReceipt>('GET', `/api/pos/receipts?${params}`)
}
export const emailReceipt = (id: string, email: string) => ask('POST', `/api/pos/receipts/${id}/email`, { email })

/** Bill changes and prices for a total of nothing are easy to miss, so the bill says it. */
export const isReturn = computed(() => money.compare(sums.value.total, 0) < 0)

/** Keeps the page and its files on this device, so the till opens without a connection. Only over https or on localhost. */
export async function keepPage() {
  if (!('serviceWorker' in navigator) || import.meta.env.DEV) return
  try {
    await navigator.serviceWorker.register('/till-worker.js', { scope: '/till' })
    const worker = (await navigator.serviceWorker.ready).active!
    navigator.serviceWorker.addEventListener('message', (e) => { if (e.data?.type === 'kept') readyOffline.value = e.data.ok || readyOffline.value })
    await document.fonts.ready
    const entry = new URL(document.querySelector<HTMLScriptElement>('script[type="module"][src]')!.src).pathname
    const files = performance.getEntriesByType('resource').map((r) => new URL(r.name)).filter((u) => u.origin === location.origin && !u.pathname.startsWith('/api/')).map((u) => u.pathname)
    worker.postMessage({ type: 'keep', entry, files: [...files, ...[...document.querySelectorAll<HTMLLinkElement>('link[href]')].map((l) => new URL(l.href).pathname), '/logo.svg'] })
  } catch { /* without it the till still sells while the page stays open */ }
}

<script setup lang="ts">
import { usePageTitle } from '../../core/ui/title'
import { useThumbs } from '../../core/records/thumbs'
import { can } from '../../core/session'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { formatMoment, formatNumber } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { attempt, toast } from '../../core/ui/toast'
import { findCode, priceOf, search } from './bill'
import CashDialog from './CashDialog.vue'
import CloseDialog from './CloseDialog.vue'
import CouponDialog from './CouponDialog.vue'
import CustomerDialog from './CustomerDialog.vue'
import { useCustomerScreen } from './display'
import DoneDialog from './DoneDialog.vue'
import GoalDialog from './GoalDialog.vue'
import KeepDialog from './KeepDialog.vue'
import CollectDialog from './CollectDialog.vue'
import KeptDialog from './KeptDialog.vue'
import LineDialog from './LineDialog.vue'
import { lotProblem, type Lot } from './lots'
import * as money from './money'
import OpenShift from './OpenShift.vue'
import PayDialog from './PayDialog.vue'
import PinForm from './PinForm.vue'
import { canConnect, connect } from './printer'
import ReturnDialog from './ReturnDialog.vue'
import { self } from './self'
import SelfCheckout from './SelfCheckout.vue'
import SelfDialog from './SelfDialog.vue'
import ShopsDialog from './ShopsDialog.vue'
import SplitDialog from './SplitDialog.vue'
import SumsList from './SumsList.vue'
import { asks, loadAsks, reopen, roomOpen as tables, saveOrder } from './tables'

// Guests who ask for something should not wait until somebody opens the room.
const asking = setInterval(() => { if (!document.hidden && phase.value === 'open' && !tables.value) void loadAsks().catch(() => {}) }, 10_000)
onBeforeUnmount(() => clearInterval(asking))
import TablesPane from './TablesPane.vue'
import TableStrip from './TableStrip.vue'
import { add, amount, approve, approveWaiting, ask, askManager, bill, cashier, clearBill, decimals, dropHeld, held, hold, isReturn, itemOf, items, itemsAssortment, itemsAt, keepPage, loadItems, loadingItems, online, openPage, phase, readyOffline, recall, recent, retryWaiting, saveBill, setCustomer, shift, signedOut, start, sums, switchCashier, till, troubled, useCoupon, waiting } from './till'
import type { Item, Line, Receipt, ShiftSums, Unit, Waiting } from './types'

type Dialog = 'pay' | 'coupon' | 'approve' | 'customer' | 'return' | 'cash' | 'close' | 'split' | 'held' | 'recent' | 'waiting' | 'switch' | 'note' | 'goal' | 'keep' | 'kept' | 'shops' | 'collect' | 'self'
const dialog = ref<Dialog | null>(null)
const line = ref<Line | null>(null)
const receipt = ref<{ receipt: Receipt; fresh: boolean } | null>(null)
useCustomerScreen(receipt)
const closed = ref<{ sums: ShiftSums; counted: string; name: string } | null>(null)
const problem = ref('')
const retrying = ref(false)
const waitingApproval = ref<Waiting | null>(null)
async function approveRejected(managerId: string, pin: string) {
  if (waitingApproval.value) await approveWaiting(waitingApproval.value, managerId, pin)
}
async function retry(at?: number) {
  if (retrying.value) return
  retrying.value = true
  try { await attempt(() => retryWaiting(at)) } finally { retrying.value = false }
}
const tab = ref<'items' | 'bill'>('items')

// ---- finding items
const text = ref('')
const category = ref('')
const parent = ref<Item | null>(null)
const box = ref<HTMLInputElement | null>(null)
const focus = () => box.value?.focus({ preventScroll: true })
const categories = computed(() => [...new Set(items.value.map((i) => i.category).filter((c) => c !== null))].sort((a, b) => a.localeCompare(b)))
const favourites = computed(() => start.value?.favourites.flatMap((f) => { const i = itemOf(f.itemId); return i ? [{ ...i, name: f.name }] : [] }) ?? [])
const most = ref(60)
const words = computed(() => /^\s*([\d.,]+)\s*\*(.*)$/.exec(text.value))
const shown = computed(() => {
  const find = (words.value ? words.value[2]! : text.value).trim()
  if (find) return search(items.value.filter((i) => !i.hasVariants), find, most.value)
  if (parent.value) return items.value.filter((i) => i.variantOf === parent.value!.id)
  if (category.value === '' && favourites.value.length) return favourites.value
  return items.value.filter((i) => !i.variantOf && (category.value === '' || category.value === '*' || i.category === category.value)).sort((a, b) => a.name.localeCompare(b.name)).slice(0, most.value)
})
watch([category, text], () => { most.value = 60; if (text.value) parent.value = null })
const priceTag = (i: Item) => {
  const p = priceOf(i, i.units[0]!, '1', decimals.value)
  return i.hasVariants ? 'Choose…' : p == null ? 'Type a price' : amount(p)
}

async function pick(item: Item, unit?: Unit, quantity?: string) {
  // Before anything that takes time, as a scanner may already type the next code.
  text.value = ''
  if (item.hasVariants) {
    parent.value = item
    return
  }
  const real = itemOf(item.id)!
  const added = await add(real, unit, quantity)
  // Something weighed, or without a price, needs a word more.
  if ((!quantity && added.decimals > 0) || (added.list === null && money.isZero(added.price)) || real.tracking === 'SERIAL') openLine(added)
  else focus()
}
const asked = ref('')
function openLine(l: Line, why = '') {
  asked.value = why
  line.value = l
}
/** A scanned batch or serial number. */
async function byNumber(number: string): Promise<boolean> {
  if (!online.value || !items.value.some((i) => i.tracking)) return false
  const lot = await ask<Lot[]>('GET', `/api/pos/lots?till=${shift.value!.tillId}&number=${encodeURIComponent(number)}`).then((all) => all[0], () => undefined)
  const item = lot && itemOf(lot.itemId)
  if (!item) return false
  text.value = ''
  if (bill.value.lines.some((l) => l.itemId === item.id && !l.returnsLine && item.tracking === 'SERIAL' && l.lots?.includes(lot.number))) {
    toast(`${lot.number} is on the bill already.`, true)
    return true
  }
  const added = await add(item)
  added.lots = [...(added.lots ?? []), lot.number]
  await saveBill()
  return true
}
/** Right after opening, a scan can be quicker than the first list of items. */
const itemsCame = () => new Promise<void>((done) => {
  if (items.value.length || !loadingItems.value) return done()
  const stop = watch(loadingItems, (busy) => { if (!busy) { stop(); done() } })
})
async function enter() {
  await itemsCame()
  const times = words.value ? money.typed(words.value[1]!) : null
  const find = (words.value ? words.value[2]! : text.value).trim()
  if (!find) return
  const hit = findCode(items.value, find, start.value!.settings.weighPrefix)
  const only = shown.value.length === 1 ? shown.value[0]! : null
  if (hit?.item.hasVariants) return pick(hit.item)
  if (hit) return pick(hit.item, hit.unit, times ? money.multiply(times, hit.quantity) : hit.quantity === '1' && hit.unit.decimals ? undefined : hit.quantity)
  if (only) return pick(only, undefined, times ?? undefined)
  if (!shown.value.length) {
    if (await byNumber(find)) return
    toast(`Nothing found for "${find}".`, true)
    box.value?.select()
  }
}

// ---- the bill
const back = (l: Line) => money.compare(l.quantity, 0) < 0
const canPay = computed(() => bill.value.lines.length > 0)
const atTable = ref<string | null>(null)
async function pay() {
  const missing = bill.value.lines.find((l) => l.list === null && !l.returnsLine && money.isZero(l.price))
  if (missing) return (line.value = missing)
  const unnumbered = bill.value.lines.find((l) => lotProblem(l, itemOf(l.itemId), l.lots ?? []))
  if (unnumbered) return openLine(unnumbered, lotProblem(unnumbered, itemOf(unnumbered.itemId), unnumbered.lots ?? []))
  if (!canPay.value) return
  atTable.value = bill.value.order?.id ?? null
  // Without a connection the sale is matched with the table when it is sent.
  if (online.value && atTable.value && !(await attempt(() => saveOrder()))) return
  dialog.value = askManager.value ? 'approve' : 'pay'
}
function finished(done: Receipt) {
  dialog.value = null
  receipt.value = { receipt: done, fresh: true }
  tab.value = 'items'
  parent.value = null
  // Others at the table may still have to pay.
  if (atTable.value) reopen(atTable.value).then(() => { tab.value = 'bill' }, () => { tables.value = true })
}
const clearing = ref(false)
function shiftClosed(of: ShiftSums, counted: string, name: string) {
  closed.value = { sums: of, counted, name }
  dialog.value = null
  phase.value = 'closed'
}
async function holdBill() {
  if (bill.value.lines.length) await hold(bill.value.customer?.name ?? '')
  tab.value = 'items'
}
const close = () => { dialog.value = null; line.value = null; asked.value = ''; receipt.value = null; clearing.value = false; focus() }

const menu = computed(() => [
  [
    { label: 'Return or exchange', icon: 'i-lucide-undo-2', disabled: !online.value || !!bill.value.order, onSelect: () => { dialog.value = 'return' } },
    { label: 'Keep for a customer', icon: 'i-lucide-package-plus', disabled: !online.value || !bill.value.lines.length || !!bill.value.order || !!bill.value.layaway, onSelect: () => { dialog.value = 'keep' } },
    { label: 'Kept for customers', icon: 'i-lucide-package-search', disabled: !online.value, onSelect: () => { dialog.value = 'kept' } },
    ...(start.value?.collects ? [{ label: 'Online orders to collect', icon: 'i-lucide-shopping-basket', disabled: !online.value, onSelect: () => { dialog.value = 'collect' } }] : []),
    ...(start.value?.stock ? [{ label: 'Stock in other shops', icon: 'i-lucide-store', disabled: !online.value, onSelect: () => { dialog.value = 'shops' } }] : []),
    { label: 'Last receipts', icon: 'i-lucide-receipt', onSelect: () => { dialog.value = 'recent' } },
    { label: 'Cash in or out', icon: 'i-lucide-arrow-left-right', onSelect: () => { dialog.value = 'cash' } },
    { label: 'My goal', icon: 'i-lucide-target', disabled: !online.value, onSelect: () => { dialog.value = 'goal' } },
  ],
  [
    { label: 'Switch cashier', icon: 'i-lucide-id-card', disabled: !online.value, onSelect: () => { dialog.value = 'switch' } },
    { label: 'Get items again', icon: 'i-lucide-refresh-cw', disabled: !online.value, onSelect: () => void attempt(loadItems, 'Items and prices are up to date') },
    { label: 'Open the customer screen', icon: 'i-lucide-monitor-smartphone', onSelect: () => { window.open('/till/customer', 'till-customer', 'popup,width=900,height=700') } },
    { label: 'Self checkout', icon: 'i-lucide-scan-barcode', disabled: !online.value || !!bill.value.lines.length, onSelect: () => { dialog.value = 'self' } },
    ...(canConnect ? [{ label: 'Connect the receipt printer', icon: 'i-lucide-printer', onSelect: () => void attempt(() => connect(true)) }] : []),
  ],
  [
    { label: 'Close the shift', icon: 'i-lucide-lock', onSelect: () => { dialog.value = 'close' } },
    { label: 'Leave the till', icon: 'i-lucide-log-out', onSelect: () => location.assign('/') },
  ],
])

function keys(event: KeyboardEvent) {
  if (self.value.on || phase.value !== 'open' || dialog.value || line.value || receipt.value || clearing.value) return
  const go: Record<string, () => unknown> = { F2: () => { dialog.value = 'customer' }, F4: holdBill, F9: pay }
  if (go[event.key]) {
    event.preventDefault()
    void go[event.key]!()
    return
  }
  // A scanner types wherever the cursor is, so typing always ends up in the box.
  const at = event.target as HTMLElement
  if (event.key.length === 1 && !event.ctrlKey && !event.metaKey && !event.altKey && event.key !== ' ' && !/^(INPUT|TEXTAREA|SELECT)$/.test(at.tagName)) focus()
}
function warn(event: BeforeUnloadEvent) { if (loadingItems.value && !items.value.length) event.preventDefault() }
onMounted(async () => {
  addEventListener('keydown', keys)
  addEventListener('beforeunload', warn)
  try {
    await openPage()
    void connect(false).catch(() => {})
    void keepPage()
  } catch (error) { problem.value = (error as Error).message }
})
onBeforeUnmount(() => { removeEventListener('keydown', keys); removeEventListener('beforeunload', warn) })
// The till holds on to this tab while it is open, so it is left with a fresh page.
onBeforeRouteLeave((to) => { location.assign(to.fullPath); return false })
// Without a network, or without the right to see items, the tiles show names only.
const thumb = useThumbs(computed(() => 'catalogue.item'), computed(() => shown.value.map((i) => i.id)), computed(() => online.value && can('catalogue.item.view')))
usePageTitle(() => 'Till')
</script>

<template>
  <SelfCheckout v-if="self.on && phase === 'open'" @finished="receipt = $event && { receipt: $event, fresh: true }" />
  <main v-else class="flex h-dvh flex-col overflow-hidden bg-page">
    <h1 class="sr-only">Till</h1>
    <header class="flex min-h-14 shrink-0 items-center gap-2 border-b border-line bg-panel px-3 sm:px-4">
      <img src="/logo.svg" alt="" class="size-7" />
      <div class="min-w-0 flex-1 leading-tight"><p class="truncate text-sm font-semibold">{{ till?.name ?? start?.company.name ?? 'Till' }}</p><p v-if="shift" class="truncate text-xs text-quiet">{{ shift.name }}, {{ cashier?.name }}</p></div>
      <UButton v-if="waiting.length" size="sm" :color="troubled ? 'error' : 'warning'" variant="soft" icon="i-lucide-cloud-upload" @click="dialog = 'waiting'">{{ waiting.length }}<span class="max-sm:sr-only"> not sent</span></UButton>
      <span v-if="phase === 'open'" class="flex items-center gap-1.5 rounded-full border border-line px-2.5 py-1 text-xs font-medium" role="status" :title="readyOffline ? 'This till also opens without a connection.' : ''"><span class="size-2 rounded-full" :class="online ? 'bg-success' : 'bg-warning'" aria-hidden="true" />{{ online ? 'Online' : 'Offline' }}</span>
      <UButton v-if="phase === 'open' && start?.tables && !bill.order" size="sm" color="neutral" variant="outline" :icon="tables ? 'i-lucide-scan-barcode' : 'i-lucide-layout-grid'" :disabled="!online" @click="tables = !tables">{{ tables ? 'Sell' : 'Tables' }}<span v-if="!tables && asks.length" class="rounded-full bg-brand px-1.5 text-xs font-semibold text-white dark:text-black">{{ asks.length }}<span class="sr-only"> asked by guests</span></span></UButton>
      <UDropdownMenu v-if="phase === 'open'" :items="menu"><UButton color="neutral" variant="outline" icon="i-lucide-menu" aria-label="More" /></UDropdownMenu>
      <UButton v-else color="neutral" variant="ghost" icon="i-lucide-log-out" @click="$router.push('/')">Leave</UButton>
    </header>
    <p v-if="signedOut" role="alert" class="shrink-0 bg-warning/15 px-4 py-2 text-sm">You were signed out. Sales are kept on this device until you <a href="/sign-in?next=/till" class="link">sign in again</a>.</p>

    <p v-if="problem" role="alert" class="m-auto p-6 text-bad">{{ problem }}</p>
    <p v-else-if="phase === 'loading'" class="m-auto text-quiet">Opening the till…</p>
    <div v-else-if="phase === 'other'" class="m-auto max-w-sm p-6 text-center"><p class="font-semibold">The till is open in another tab</p><p class="mt-1 text-sm text-quiet">Go on there, or close that tab and reload this one.</p></div>
    <div v-else-if="closed" class="grid flex-1 place-items-center overflow-y-auto p-4">
      <section class="panel w-full max-w-md p-5 sm:p-6">
        <h2 class="text-lg font-semibold">{{ closed.name }} is closed</h2>
        <p class="mt-3 rounded-xl px-4 py-3 text-sm" :class="money.compare(closed.counted, closed.sums.cash) ? 'bg-warning/15' : 'bg-success/10'">
          {{ money.compare(closed.counted, closed.sums.cash) ? `The drawer has ${amount(money.subtract(closed.counted, closed.sums.cash).replace('-', ''))} ${money.compare(closed.counted, closed.sums.cash) > 0 ? 'more' : 'less'} than it should.` : 'The cash is exactly right.' }}
        </p>
        <SumsList class="mt-4" :sums="closed.sums" />
        <div class="mt-5 flex gap-2"><UButton size="lg" @click="closed = null">Open the next shift</UButton><UButton size="lg" color="neutral" variant="outline" @click="$router.push('/')">Leave</UButton></div>
      </section>
    </div>
    <OpenShift v-else-if="phase !== 'open'" />

    <TablesPane v-else-if="tables" @done="tables = false; tab = bill.lines.length ? 'bill' : 'items'" />
    <div v-else class="grid min-h-0 flex-1 lg:grid-cols-[minmax(0,1fr)_25rem]">
      <section class="flex min-h-0 min-w-0 flex-col" :class="{ 'max-lg:hidden': tab === 'bill' }" aria-label="Items">
        <form class="shrink-0 p-3 pb-2 sm:p-4 sm:pb-2" role="search" @submit.prevent="enter">
          <div class="relative">
            <UIcon name="i-lucide-scan-barcode" class="pointer-events-none absolute top-1/2 left-3.5 size-5 -translate-y-1/2 text-quiet" />
            <input ref="box" v-model="text" class="input min-h-12 pl-11 text-base" aria-label="Scan or search" placeholder="Scan or search. 3*tea adds three" autocomplete="off" autocapitalize="off" spellcheck="false" enterkeyhint="go" autofocus @keydown.esc="text = ''" />
          </div>
        </form>
        <p v-if="itemsAssortment && !text" class="px-3 pb-2 text-xs text-quiet sm:px-4">Assortment · {{ itemsAssortment.name }}</p>
        <div v-if="!text && !parent" class="flex shrink-0 gap-2 overflow-x-auto px-3 pb-2 sm:px-4" role="group" aria-label="Categories">
          <button v-for="c in [...(favourites.length ? [['', 'Favourites']] : []), ['*', 'All items'], ...categories.map((c) => [c, c])]" :key="c[0]" type="button" class="shrink-0 rounded-full border px-3.5 py-1.5 text-sm font-medium" :class="category === c[0] || (!favourites.length && !category && c[0] === '*') ? 'border-brand bg-brand/10 text-brand' : 'border-line bg-panel hover:bg-raised'" :aria-pressed="category === c[0]" @click="category = c[0]!">{{ c[1] }}</button>
        </div>
        <div v-if="parent" class="flex shrink-0 items-center gap-2 px-3 pb-2 sm:px-4"><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-arrow-left" @click="parent = null">Back</UButton><p class="font-medium">{{ parent.name }}</p></div>
        <div class="min-h-0 flex-1 overflow-y-auto px-3 pb-3 sm:px-4 sm:pb-4">
          <div class="grid grid-cols-[repeat(auto-fill,minmax(9.5rem,1fr))] gap-2.5">
            <button v-for="i in shown" :key="i.id" type="button" class="flex min-h-24 flex-col justify-between rounded-xl border border-line bg-panel p-3 text-left shadow-xs transition-colors hover:border-brand active:bg-brand/8" @click="pick(i)">
              <img v-if="thumb(i.id)" :src="thumb(i.id)!" alt="" loading="lazy" class="mb-2 h-20 w-full rounded-lg object-cover" @error="($event.target as HTMLElement).hidden = true" />
              <span class="line-clamp-2 text-sm font-medium">{{ parent && i.variant ? i.variant : i.name }}</span><span class="mt-2 flex items-baseline justify-between gap-2 text-sm"><span class="truncate text-xs text-quiet">{{ i.code }}</span><span class="shrink-0 tabular-nums" :class="i.hasVariants ? 'text-quiet' : 'font-semibold'">{{ priceTag(i) }}</span></span>
            </button>
          </div>
          <UButton v-if="shown.length === most" class="mt-3" color="neutral" variant="outline" @click="most += 120">Show more</UButton>
          <p v-if="!shown.length" class="py-10 text-center text-sm text-quiet">{{ loadingItems ? 'Getting the items…' : items.length ? 'Nothing found.' : 'There are no items to sell yet. Add them under Catalogue.' }}</p>
          <p v-else-if="itemsAt && !online" class="pt-3 text-xs text-quiet">Prices as of {{ formatMoment(itemsAt) }}.</p>
        </div>
      </section>

      <section class="flex min-h-0 min-w-0 flex-col border-line bg-panel lg:border-l" :class="{ 'max-lg:hidden': tab === 'items' }" aria-label="Bill">
        <div class="flex shrink-0 items-center gap-2 border-b border-line p-3">
          <button type="button" class="flex min-h-10 min-w-0 flex-1 items-center gap-2 rounded-lg px-2 text-left text-sm hover:bg-raised disabled:opacity-60" :disabled="(!online && !bill.customer) || !!bill.layaway" @click="dialog = 'customer'">
            <UIcon name="i-lucide-user" class="size-4.5 shrink-0 text-quiet" /><span class="truncate" :class="bill.customer ? 'font-medium' : 'text-quiet'">{{ bill.customer?.name ?? 'Customer' }}</span><span v-if="bill.customer?.level" class="shrink-0 text-quiet">{{ bill.customer.level }}</span><span v-if="bill.customer?.points" class="shrink-0 text-quiet">{{ bill.customer.points }} points</span><span v-if="bill.customer?.blocked" class="text-bad">blocked</span>
          </button>
          <UButton v-if="bill.customer && !bill.layaway" color="neutral" variant="ghost" icon="i-lucide-x" aria-label="Without a customer" @click="setCustomer(null)" />
          <UButton v-if="held.length && !bill.order" color="neutral" variant="outline" size="sm" icon="i-lucide-pause" @click="dialog = 'held'">{{ held.length }} held</UButton>
        </div>
        <TableStrip v-if="bill.order" />
        <p v-if="bill.layaway" class="shrink-0 border-b border-line bg-raised px-4 py-2 text-sm">Kept as {{ bill.layaway.number }}. {{ amount(bill.layaway.paid) }} is paid already, use it as store credit.</p>
        <ol class="min-h-0 flex-1 divide-y divide-line overflow-y-auto" aria-label="Lines">
          <li v-for="(l, i) in bill.lines" :key="l.id"><button type="button" class="flex w-full items-start gap-3 px-4 py-3 text-left text-sm hover:bg-raised" @click="line = l">
            <span class="min-w-9 shrink-0 rounded-md bg-raised px-1.5 py-0.5 text-center font-semibold tabular-nums">{{ formatNumber(money.short(l.quantity)) }}</span>
            <span class="min-w-0 flex-1"><span class="block font-medium">{{ l.name }}</span><span class="block text-quiet tabular-nums">{{ amount(l.price) }}{{ l.symbol ? ` / ${l.symbol}` : '' }}<template v-if="l.discount">, {{ formatNumber(l.discount) }}% off</template></span><span v-if="back(l)" class="text-bad">{{ l.damaged ? 'Comes back damaged' : 'Comes back' }}</span><span v-if="l.note" class="block text-quiet italic">{{ l.note }}</span><span v-if="l.lots?.length" class="block break-words text-quiet">No. {{ l.lots.join(', ') }}</span></span>
            <span class="shrink-0 font-medium tabular-nums">{{ amount(sums.lines[i]!.shown) }}</span>
          </button></li>
          <li v-if="!bill.lines.length" class="px-4 py-16 text-center text-sm text-quiet">Scan something to begin.</li>
        </ol>
        <div class="shrink-0 space-y-3 border-t border-line p-4">
          <dl class="space-y-1 text-sm">
            <div v-if="bill.coupon" class="flex items-center justify-between"><dt>{{ bill.coupon.name }}, {{ formatNumber(bill.coupon.percent) }}% off</dt><dd><UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-x" aria-label="Without this code" @click="useCoupon(null)" /></dd></div>
            <div v-if="!money.isZero(sums.tax)" class="flex justify-between text-quiet"><dt>{{ bill.included ? 'Tax in the prices' : 'Tax' }}</dt><dd class="tabular-nums">{{ amount(sums.tax) }}</dd></div>
            <div v-if="!money.isZero(sums.rounding)" class="flex justify-between text-quiet"><dt>Rounding</dt><dd class="tabular-nums">{{ amount(sums.rounding) }}</dd></div>
            <div class="flex items-baseline justify-between"><dt class="font-medium">Total</dt><dd class="text-2xl font-semibold tabular-nums" aria-live="polite">{{ amount(sums.total) }}</dd></div>
          </dl>
          <UButton v-if="bill.lines.length && start?.coupons.length && !bill.coupon && !bill.layaway" color="neutral" variant="ghost" size="sm" icon="i-lucide-ticket-percent" @click="dialog = 'coupon'">Discount code</UButton>
          <div v-if="bill.lines.length" class="grid grid-cols-4 gap-2">
            <UButton color="neutral" variant="outline" icon="i-lucide-pause" class="justify-center" :disabled="!!bill.order" @click="holdBill">Hold</UButton>
            <UButton color="neutral" variant="outline" icon="i-lucide-split" class="justify-center" :disabled="!!bill.layaway || bill.lines.some((l) => l.returnsLine)" @click="dialog = 'split'">Split</UButton>
            <UButton color="neutral" variant="outline" icon="i-lucide-sticky-note" class="justify-center" @click="dialog = 'note'">Note</UButton>
            <UButton color="neutral" variant="outline" icon="i-lucide-trash-2" class="justify-center" :disabled="!!bill.order" @click="clearing = true">Clear</UButton>
          </div>
          <UButton size="xl" block class="min-h-13 justify-center text-base" :disabled="!canPay" @click="pay">{{ isReturn ? 'Give back' : 'Pay' }}</UButton>
        </div>
      </section>
    </div>

    <button v-if="phase === 'open' && !closed && !tables" type="button" class="m-3 flex min-h-13 shrink-0 items-center justify-between rounded-xl px-4 font-semibold lg:hidden" :class="tab === 'items' ? 'main-button' : 'quiet-button'" @click="tab = tab === 'items' ? 'bill' : 'items'">
      <template v-if="tab === 'items'"><span>Bill, {{ bill.lines.length }} {{ bill.lines.length === 1 ? 'line' : 'lines' }}</span><span class="tabular-nums">{{ amount(sums.total) }}</span></template><span v-else class="mx-auto">Add more items</span>
    </button>

    <LineDialog v-if="line" :key="line.id" :line="line" :ask="asked" @close="close" />
    <PayDialog v-if="dialog === 'pay'" @close="close" @done="finished" />
    <KeepDialog v-if="dialog === 'keep'" @close="close" @customer="dialog = 'customer'" />
    <CollectDialog v-if="dialog === 'collect'" @close="close" />
    <KeptDialog v-if="dialog === 'kept'" @close="close" @collected="close(); tab = 'bill'" />
    <ShopsDialog v-if="dialog === 'shops'" @close="close" />
    <GoalDialog v-if="dialog === 'goal'" @close="close" />
    <SelfDialog v-if="dialog === 'self'" @close="close" />
    <DoneDialog v-if="receipt" :receipt="receipt.receipt" :fresh="receipt.fresh" @close="close" />
    <CouponDialog v-if="dialog === 'coupon'" @close="close" />
    <CustomerDialog v-if="dialog === 'customer'" @close="close" />
    <ReturnDialog v-if="dialog === 'return'" @close="close(); tab = 'bill'" />
    <CashDialog v-if="dialog === 'cash'" @close="close" />
    <SplitDialog v-if="dialog === 'split'" @close="close" />
    <CloseDialog v-if="dialog === 'close'" @close="close" @closed="shiftClosed" />
    <ModalDialog v-if="dialog === 'approve'" title="A manager has to approve this" @close="close">
      <p class="mb-4 text-sm text-quiet">{{ online ? 'The bill has a return or a large discount.' : 'Approval needs a connection. Take the discount off, or wait.' }}</p>
      <PinForm v-if="online" managers button="Approve" :work="approve" @done="dialog = 'pay'" />
    </ModalDialog>
    <ModalDialog v-if="dialog === 'switch'" title="Switch cashier" @close="close"><PinForm button="Switch" :work="switchCashier" @done="close" /></ModalDialog>
    <ModalDialog v-if="dialog === 'note'" title="Note for this sale" @close="saveBill().then(close)"><form class="space-y-4" @submit.prevent="saveBill().then(close)"><textarea v-model="bill.note" class="input min-h-24" aria-label="Note" maxlength="1000" autofocus /><UButton type="submit">Save</UButton></form></ModalDialog>
    <ModalDialog v-if="clearing" title="Clear this bill?" @close="close"><p class="mb-4 text-sm text-quiet">All {{ bill.lines.length }} lines are removed.</p><div class="flex gap-2"><UButton color="error" @click="clearBill().then(close)">Clear it</UButton><UButton color="neutral" variant="outline" @click="close">Keep it</UButton></div></ModalDialog>
    <ModalDialog v-if="dialog === 'held'" title="Held bills" @close="close">
      <ul class="divide-y divide-line">
        <li v-for="b in held" :key="b.key" class="flex items-center gap-2 py-2 text-sm">
          <button type="button" class="min-w-0 flex-1 rounded-lg px-2 py-1.5 text-left hover:bg-raised" @click="recall(b).then(() => { close(); tab = 'bill' })"><span class="block truncate font-medium">{{ b.name || b.lines.map((l) => l.name).join(', ') }}</span><span class="text-quiet">{{ b.lines.length }} {{ b.lines.length === 1 ? 'line' : 'lines' }}, {{ formatMoment(b.heldAt) }}</span></button>
          <UButton color="neutral" variant="ghost" icon="i-lucide-trash-2" aria-label="Throw this bill away" @click="dropHeld(b)" />
        </li>
        <li v-if="!held.length" class="py-3 text-sm text-quiet">There are none.</li>
      </ul>
    </ModalDialog>
    <ModalDialog v-if="dialog === 'recent'" title="Last receipts" @close="close">
      <ul class="divide-y divide-line"><li v-for="r in recent" :key="r.number"><button type="button" class="flex min-h-12 w-full items-center justify-between gap-3 rounded-lg px-2 text-left text-sm hover:bg-raised" @click="dialog = null; receipt = { receipt: r, fresh: false }"><span><span class="block font-medium">{{ r.number }}</span><span class="text-quiet">{{ formatMoment(r.soldAt) }}</span></span><span class="tabular-nums">{{ amount(r.total) }}</span></button></li><li v-if="!recent.length" class="py-3 text-sm text-quiet">Nothing was sold on this device yet.</li></ul>
    </ModalDialog>
    <ModalDialog v-if="dialog === 'waiting'" title="Not sent yet" @close="waitingApproval = null; close()">
      <div v-if="waitingApproval" class="space-y-3">
        <p class="text-sm">{{ waitingApproval.title }} needs a current manager approval.</p>
        <PinForm managers button="Approve and retry" :work="approveRejected" @done="waitingApproval = null" />
        <UButton color="neutral" variant="outline" @click="waitingApproval = null">Back to receipts</UButton>
      </div>
      <template v-else>
      <p class="text-sm text-quiet">Pending entries send automatically when the till reconnects. Keep this browser’s data until the list is clear.</p>
      <ul class="mt-3 divide-y divide-line text-sm">
        <li v-for="w in waiting" :key="w.at" class="flex items-start justify-between gap-3 py-2">
          <div>
            <p class="font-medium">{{ w.title }}</p>
            <p v-if="w.problem" class="text-bad">Rejected · {{ w.problem }}</p>
            <p v-else class="text-quiet">Pending</p>
          </div>
          <UButton v-if="w.crossStore && w.rejectedStatus === 403" size="xs" variant="outline" color="neutral" :disabled="retrying || !online || signedOut || !start" @click="waitingApproval = w">Get approval</UButton>
          <UButton v-else size="xs" variant="outline" color="neutral" :disabled="retrying || !online || signedOut" :aria-label="`Retry ${w.title}`" @click="retry(w.at)">Retry</UButton>
        </li>
      </ul>
      <p v-if="!waiting.length" role="status" class="mt-3 text-sm">All entries sent.</p>
      <p v-if="troubled" class="mt-3 text-sm">Resolve the reported issue, then retry the original entry. Ask a manager for help if the issue persists.</p>
      <UButton v-if="waiting.length" class="mt-4" icon="i-lucide-send" :loading="retrying" :disabled="!online || signedOut" @click="retry()">Send now</UButton>
      </template>
    </ModalDialog>
  </main>
</template>

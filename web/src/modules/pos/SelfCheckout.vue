<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useThumbs } from '../../core/records/thumbs'
import { can } from '../../core/session'
import { formatNumber } from '../../core/format'
import { useForm } from '../../core/ui/form'
import { findCode, priceOf, search } from './bill'
import * as money from './money'
import PinForm from './PinForm.vue'
import { connected, printDirect } from './printer'
import ReceiptPaper from './ReceiptPaper.vue'
import { needsStaff, pieces, self, setSelf, withGift } from './self'
import { add, amount, ask, bill, change, clearBill, decimals, finish, itemOf, items, online, removeLine, start, sums, till, useCoupon } from './till'
import CardReader from './CardReader.vue'
import type { CardPayment, Item, Line, Method, Payment, Receipt, Unit } from './types'

/** What customers use alone. There is no way from here to the rest of the app without a PIN. */
const emit = defineEmits<{ finished: [Receipt | null] }>()
type Step = 'shop' | 'pay' | 'gift' | 'machine' | 'help' | 'staff' | 'done'
const step = ref<Step>('shop')
const text = ref('')
const note = ref('')
const parent = ref<Item | null>(null)
const done = ref<Receipt | null>(null)
/** What waits for a look by the staff. */
const asked = ref<{ item: Item; unit: Unit; quantity: string } | null>(null)
const reason = ref('')
const lines = computed(() => bill.value.lines)
const count = computed(() => pieces(lines.value))

// ---- finding
const favourites = computed(() => start.value!.favourites.flatMap((f) => { const i = itemOf(f.itemId); return i ? [{ ...i, name: f.name }] : [] }))
const shown = computed(() => {
  if (parent.value) return items.value.filter((i) => i.variantOf === parent.value!.id)
  return text.value.trim() ? search(items.value.filter((i) => !i.hasVariants), text.value, 24) : favourites.value
})
const thumb = useThumbs(computed(() => 'catalogue.item'), computed(() => shown.value.map((i) => i.id)), computed(() => online.value && can('catalogue.item.view')))
const price = (i: Item) => { const p = priceOf(i, i.units[0]!, '1', decimals.value); return p == null ? '' : amount(p) }

async function put(chosen: Item, unit?: Unit, quantity?: string) {
  text.value = ''
  note.value = ''
  if (chosen.hasVariants) return void (parent.value = chosen)
  const item = itemOf(chosen.id)!
  const by = unit ?? item.units[0]!
  const why = needsStaff(item, priceOf(item, by, quantity ?? '1', decimals.value) !== null, !quantity && by.decimals > 0, start.value!.settings.giftItemId, self.value.staff)
  parent.value = null
  if (why) {
    asked.value = why === 'look' ? { item, unit: by, quantity: quantity ?? '1' } : null
    reason.value = why === 'look' ? `A member of staff has to look at “${item.name}” first.` : `A member of staff has to add “${item.name}” for you.`
    step.value = 'help'
    return
  }
  await add(item, by, quantity)
}
async function code(typed: string) {
  const hit = findCode(items.value, typed, start.value!.settings.weighPrefix)
  if (hit) return put(hit.item, hit.unit, hit.quantity === '1' && hit.unit.decimals ? undefined : hit.quantity)
  if (shown.value.length === 1 && text.value.trim()) return put(shown.value[0]!)
  if (!shown.value.length || !text.value.trim()) note.value = 'We do not know this code. Try again, or ask for help.'
}
const more = (l: Line, by: number) => { const next = Number(l.quantity) + by; return next > 0 ? change(l, String(next)) : removeLine(l) }

// A scanner types very fast and ends with Enter, wherever the cursor is.
let scanned = ''
function keys(event: KeyboardEvent) {
  alive()
  if (step.value !== 'shop' || /^(INPUT|TEXTAREA|SELECT)$/.test((event.target as HTMLElement).tagName) || event.ctrlKey || event.metaKey || event.altKey) return
  if (event.key === 'Enter' && scanned) {
    event.preventDefault()
    const all = scanned
    scanned = ''
    void code(all)
  } else if (event.key.length === 1) scanned += event.key
}

// ---- paying
const methods = computed(() => start.value!.methods.filter((m) => ['CARD', 'WALLET', 'GIFT'].includes(m.kind)))
const method = ref<Method | null>(null)
const card = ref<{ method: Method; code: string; amount: string } | null>(null)
const cardCode = ref('')
const left = computed(() => (card.value ? money.subtract(sums.value.total, card.value.amount) : sums.value.total))
const form = useForm()
const coupon = ref('')
const couponNote = ref('')
async function takeCoupon() { couponNote.value = await useCoupon(coupon.value); if (!couponNote.value) coupon.value = '' }
function toPay() { note.value = ''; card.value = null; form.problem.value = ''; step.value = 'pay'; if (money.isZero(sums.value.total)) void form.submit(() => settle(null, null)) }
function choose(m: Method) { method.value = m; cardCode.value = ''; form.problem.value = ''; step.value = m.kind === 'GIFT' ? 'gift' : 'machine' }
const takeCard = () => form.submit(async () => {
  const found = await ask<{ code: string; balance: string }>('GET', `/api/pos/gift-cards/${encodeURIComponent(cardCode.value.trim())}`)
  const part = withGift(sums.value.total, found.balance)
  if (money.isZero(part.amount)) throw new Error('This card is empty.')
  card.value = { method: method.value!, code: found.code, amount: part.amount }
  if (money.isZero(part.left)) await settle(null, null)
  else step.value = 'pay'
})
const reference = ref('')
async function settle(by: Method | null, slip: string | null) {
  const payments: Payment[] = card.value ? [{ methodId: card.value.method.id, name: card.value.method.name, kind: card.value.method.kind, amount: card.value.amount, received: null, reference: card.value.code }] : []
  if (by) payments.push({ methodId: by.id, name: by.name, kind: by.kind, amount: left.value, received: null, reference: slip })
  done.value = await finish(payments)
  emit('finished', done.value)
  step.value = 'done'
}
/** The reader told us itself, so nobody of the staff has to look. When saving fails, the next try finds the same payment. */
const paidOnReader = (p: CardPayment) => form.submit(async () => { step.value = 'pay'; await settle(method.value!, p.reference) })
/** The machine has said yes, and somebody of the staff saw it. */
async function confirmed(who: string, pin: string) {
  await ask('POST', '/api/pos/pin', { cashierId: who, pin })
  await settle(method.value!, reference.value.trim() || null)
  reference.value = ''
}

// ---- staff
const check = (who: string, pin: string) => ask('POST', '/api/pos/pin', { cashierId: who, pin })
async function looked() {
  const a = asked.value!
  asked.value = null
  step.value = 'shop'
  await add(a.item, a.unit, a.quantity)
}
const leave = () => { emit('finished', null); setSelf({ on: false }) }
async function print() {
  if (!connected()) return window.print()
  try { await printDirect(done.value!, start.value!) } catch { window.print() }
}

// ---- nobody there any more
const IDLE = 90, LAST = 20
const quiet = ref(0)
const alive = () => { quiet.value = 0 }
async function fresh() {
  if (lines.value.length) await clearBill()
  text.value = note.value = coupon.value = couponNote.value = ''
  parent.value = asked.value = done.value = card.value = null
  emit('finished', null)
  step.value = 'shop'
  alive()
}
const clock = setInterval(() => {
  const busy = step.value === 'machine' || step.value === 'help' || form.busy.value || (step.value === 'shop' && !lines.value.length && !text.value && !parent.value)
  if (busy) return alive()
  if (++quiet.value >= (step.value === 'done' ? 15 : IDLE + LAST)) void fresh()
}, 1000)
const going = computed(() => step.value !== 'done' && quiet.value >= IDLE)
watch(step, alive)
onMounted(() => { addEventListener('keydown', keys); addEventListener('pointerdown', alive) })
onBeforeUnmount(() => { clearInterval(clock); removeEventListener('keydown', keys); removeEventListener('pointerdown', alive) })
</script>

<template>
  <main class="flex h-dvh flex-col overflow-hidden bg-page">
    <header class="flex min-h-16 shrink-0 items-center gap-3 border-b border-line bg-panel px-4 sm:px-6">
      <h1 class="min-w-0 flex-1 truncate text-lg font-semibold">{{ start!.company.name }}</h1>
      <UButton v-if="step !== 'help' && step !== 'staff' && step !== 'done'" size="lg" color="neutral" variant="outline" icon="i-lucide-hand" @click="reason = 'Somebody is coming to help you.'; asked = null; step = 'help'">Help</UButton>
      <UButton v-if="step !== 'staff'" size="lg" color="neutral" variant="ghost" icon="i-lucide-lock" @click="step = 'staff'">Staff</UButton>
    </header>
    <p v-if="!online" role="status" class="shrink-0 bg-warning/15 px-4 py-3 text-center">There is no connection now. You can go on scanning. To pay, please ask our staff.</p>

    <div v-if="step === 'shop'" class="grid min-h-0 flex-1 max-lg:grid-rows-[minmax(0,1fr)_minmax(0,1fr)] lg:grid-cols-[minmax(0,1fr)_28rem]">
      <section class="flex min-h-0 min-w-0 flex-col gap-4 overflow-y-auto p-4 sm:p-6" aria-label="Find things">
        <p v-if="!lines.length && !text && !parent" class="text-2xl font-semibold tracking-tight sm:text-3xl">Scan your first thing</p>
        <form role="search" class="relative" @submit.prevent="code(text)"><UIcon name="i-lucide-search" class="pointer-events-none absolute top-1/2 left-4 size-5 -translate-y-1/2 text-quiet" /><input v-model="text" class="input min-h-14 pl-12 text-lg" aria-label="Search for things without a code" placeholder="No code? Type its name" autocomplete="off" spellcheck="false" @input="parent = null; note = ''" /></form>
        <p v-if="note" role="alert" class="rounded-lg bg-bad/10 px-4 py-3">{{ note }}</p>
        <div v-if="parent" class="flex items-center gap-3"><UButton size="lg" color="neutral" variant="outline" icon="i-lucide-arrow-left" @click="parent = null">Back</UButton><p class="text-lg font-medium">{{ parent.name }}</p></div>
        <div class="grid grid-cols-[repeat(auto-fill,minmax(10rem,1fr))] gap-3">
          <button v-for="i in shown" :key="i.id" type="button" class="flex min-h-28 flex-col justify-between rounded-xl border border-line bg-panel p-4 text-left hover:border-brand" @click="put(i)">
            <img v-if="thumb(i.id)" :src="thumb(i.id)!" alt="" loading="lazy" class="mb-2 h-24 w-full rounded-lg object-cover" @error="($event.target as HTMLElement).hidden = true" />
            <span class="line-clamp-2 font-medium">{{ parent && i.variant ? i.variant : i.name }}</span><span class="mt-2 tabular-nums">{{ i.hasVariants ? 'Choose' : price(i) }}</span>
          </button>
        </div>
        <p v-if="text && !shown.length" class="py-6 text-center text-quiet">Nothing found.</p>
      </section>
      <section class="flex min-h-0 min-w-0 flex-col border-line bg-panel max-lg:border-t lg:border-l" aria-label="Your things">
        <p v-if="!lines.length" class="m-auto p-6 text-center text-quiet">What you scan shows up here.</p>
        <ul v-else class="min-h-0 flex-1 divide-y divide-line overflow-y-auto px-4 sm:px-6">
          <li v-for="(l, i) in lines" :key="l.id" class="flex items-center gap-3 py-3">
            <span class="min-w-0 flex-1"><span class="block break-words font-medium">{{ l.name }}</span><span class="tabular-nums">{{ amount(sums.lines[i]!.shown) }}</span></span>
            <template v-if="!l.decimals && !l.returnsLine"><UButton size="lg" color="neutral" variant="outline" :icon="Number(l.quantity) > 1 ? 'i-lucide-minus' : 'i-lucide-trash-2'" :aria-label="Number(l.quantity) > 1 ? `One ${l.name} less` : `Remove ${l.name}`" @click="more(l, -1)" /><span class="w-8 text-center text-lg tabular-nums">{{ formatNumber(l.quantity) }}</span><UButton size="lg" color="neutral" variant="outline" icon="i-lucide-plus" :aria-label="`One ${l.name} more`" @click="more(l, 1)" /></template>
            <template v-else><span class="tabular-nums">{{ formatNumber(l.quantity) }} {{ l.symbol }}</span><UButton size="lg" color="neutral" variant="outline" icon="i-lucide-trash-2" :aria-label="`Remove ${l.name}`" @click="removeLine(l)" /></template>
          </li>
        </ul>
        <div class="shrink-0 border-t border-line p-4 sm:px-6"><p class="mb-3 flex items-baseline justify-between text-2xl font-semibold"><span>Total</span><span class="tabular-nums">{{ amount(sums.total) }}</span></p><UButton size="xl" block :disabled="!lines.length || !online" @click="toPay">Pay for {{ formatNumber(count) }} {{ count === 1 ? 'thing' : 'things' }}</UButton></div>
      </section>
    </div>

    <div v-else class="grid min-h-0 flex-1 place-items-center overflow-y-auto p-4">
      <section class="panel w-full max-w-lg space-y-5 p-6 sm:p-8" :aria-label="step === 'done' ? 'Done' : 'Next step'">
        <template v-if="step === 'pay'">
          <div><h2 class="text-lg">{{ card ? `The gift card pays ${amount(card.amount)}. Left to pay` : 'To pay' }}</h2><p class="text-4xl font-semibold tabular-nums">{{ amount(left) }}</p></div>
          <div class="grid gap-3"><UButton v-for="m in methods.filter((x) => !card || x.kind !== 'GIFT')" :key="m.id" size="xl" block color="neutral" variant="outline" :icon="m.kind === 'GIFT' ? 'i-lucide-gift' : m.kind === 'CARD' ? 'i-lucide-credit-card' : 'i-lucide-smartphone'" @click="choose(m)">{{ m.name }}</UButton></div>
          <form v-if="start!.coupons.length && !card" class="flex gap-2" @submit.prevent="takeCoupon"><input v-model="coupon" class="input min-h-12" aria-label="Discount code" placeholder="Discount code" autocomplete="off" /><UButton type="submit" size="lg" color="neutral" variant="outline" :disabled="!coupon.trim()">Use</UButton></form>
          <p v-if="couponNote" role="alert" class="text-bad">{{ couponNote }}</p><p v-else-if="bill.coupon">{{ bill.coupon.name }}: {{ formatNumber(bill.coupon.percent) }}% less</p>
          <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
          <UButton size="lg" block color="neutral" variant="ghost" @click="card = null; step = 'shop'">Back to my things</UButton>
        </template>
        <form v-else-if="step === 'gift'" class="space-y-4" novalidate @submit.prevent="takeCard">
          <h2 class="text-xl font-semibold">Scan or type the code of your gift card</h2>
          <input v-model="cardCode" class="input min-h-14 text-lg" aria-label="Code of the gift card" autocomplete="off" autocapitalize="characters" autofocus />
          <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
          <UButton type="submit" size="xl" block :loading="form.busy.value" :disabled="!cardCode.trim()">Pay with this card</UButton><UButton size="lg" block color="neutral" variant="ghost" @click="form.problem.value = ''; step = 'pay'">Back</UButton>
        </form>
        <template v-else-if="step === 'machine'">
          <div><h2 class="text-xl font-semibold">Pay {{ amount(left) }} at the card machine</h2><p class="mt-1 text-quiet">{{ method!.onReader && till?.reader ? 'The till hears by itself when it worked.' : 'Then a member of staff confirms it here.' }}</p></div>
          <PinForm v-if="!method!.onReader || !till?.reader" button="The payment worked" :work="confirmed"><label v-if="method!.askReference" class="block text-sm font-medium">Number on the slip<input v-model="reference" class="input mt-1 min-h-11" autocomplete="off" /></label></PinForm>
          <CardReader v-else :method="method!" :amount="left" :patience="120" @paid="paidOnReader" @stopped="step = 'pay'" />
          <UButton v-if="!method!.onReader || !till?.reader" size="lg" block color="neutral" variant="ghost" @click="step = 'pay'">Pay another way</UButton>
        </template>
        <template v-else-if="step === 'help'">
          <div role="status" class="text-center"><UIcon name="i-lucide-hand" class="mx-auto block size-14 text-brand" /><h2 class="mt-3 text-2xl font-semibold">Please wait a moment</h2><p class="mt-2">{{ reason }}</p></div>
          <PinForm v-if="asked" button="This is fine" :work="check" @done="looked" />
          <UButton size="xl" block color="neutral" variant="outline" @click="asked = null; step = 'shop'">{{ asked ? 'Go on without it' : 'Go on' }}</UButton>
        </template>
        <template v-else-if="step === 'staff'">
          <h2 class="text-xl font-semibold">Back to the till</h2><p class="text-sm text-quiet">What was scanned stays on the bill.</p>
          <PinForm button="Open the till" :work="check" @done="leave" /><UButton size="lg" block color="neutral" variant="ghost" @click="step = 'shop'">Cancel</UButton>
        </template>
        <template v-else-if="done">
          <div role="status" class="text-center"><UIcon name="i-lucide-circle-check" class="mx-auto block size-16 text-success" /><h2 class="mt-3 text-3xl font-semibold">Thank you</h2><p class="mt-2 text-lg">{{ amount(done.total) }} paid</p></div>
          <UButton size="xl" block color="neutral" variant="outline" icon="i-lucide-printer" @click="print">Print the receipt</UButton><UButton size="xl" block @click="fresh">Finish</UButton>
        </template>
      </section>
    </div>
    <div v-if="going" class="fixed inset-0 grid place-items-center bg-black/50 p-4" role="alertdialog" aria-label="Are you still there?"><div class="panel w-full max-w-sm p-6 text-center"><p class="text-2xl font-semibold">Are you still there?</p><p class="mt-2 text-quiet">Your things are taken off in {{ IDLE + LAST - quiet }} seconds.</p><UButton class="mt-5" size="xl" block @click="alive">Yes, go on</UButton></div></div>
  </main>
  <Teleport to="body"><div v-if="done" class="till-print"><ReceiptPaper :receipt="done" :start="start!" /></div></Teleport>
</template>

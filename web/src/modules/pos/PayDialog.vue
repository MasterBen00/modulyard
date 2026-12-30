<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import CardReader from './CardReader.vue'
import * as money from './money'
import { amount, ask, bill, finish, online, start, sums, till } from './till'
import type { CardPayment, Method, Payment, Receipt } from './types'

const emit = defineEmits<{ close: []; done: [receipt: Receipt] }>()
const back = computed(() => money.compare(sums.value.total, 0) < 0)
const paid = ref<Payment[]>([])
const tipText = ref('')
const tip = computed(() => (back.value || !start.value!.settings.tips || !tipText.value.trim() ? '0' : money.typed(tipText.value)))
const tipBad = computed(() => tip.value === null || money.compare(tip.value, 0) < 0 || (tip.value.split('.')[1] ?? '').replace(/0+$/, '').length > start.value!.company.decimals)
const due = computed(() => (tipBad.value ? sums.value.total : money.round(money.add(sums.value.total, tip.value!), start.value!.company.decimals)))
const share = (percent: number) => (tipText.value = money.round(money.multiply(money.multiply(sums.value.total, percent), '0.01'), start.value!.company.decimals))
const left = computed(() => money.subtract(due.value, money.add('0', ...paid.value.map((p) => p.amount))))
const settled = computed(() => money.isZero(left.value))
const open = computed(() => (back.value ? money.negate(left.value) : left.value))

const chosen = ref<Method | null>(null)
const typed = ref('')
const reference = ref('')
const busy = ref(false)
const problem = ref('')
/** What cannot be used now, and why. */
const why = (m: Method) => {
  if (!['ACCOUNT', 'CREDIT', 'GIFT', 'POINTS'].includes(m.kind)) return ''
  if (!online.value) return 'Needs a connection'
  if (m.kind === 'GIFT') return ''
  if (!bill.value.customer) return 'Choose a customer first'
  if (m.kind === 'CREDIT' && !back.value && money.compare(bill.value.customer.credit, 0) <= 0) return 'No store credit'
  if (m.kind === 'POINTS' && !back.value && bill.value.customer.points <= 0) return 'No points'
  return ''
}
const worth = computed(() => money.round(money.multiply(bill.value.customer?.points ?? 0, start.value!.settings.pointValue ?? 0), start.value!.company.decimals))
interface Card { code: string; balance: string; expiresOn: string | null }
const card = ref<Card | null>(null)
/** Asks what is left on the card before anything is paid with it. */
async function look() {
  problem.value = ''
  busy.value = true
  try {
    card.value = await ask<Card>('GET', `/api/pos/gift-cards/${encodeURIComponent(reference.value.trim())}`)
    reference.value = card.value.code
    const taken = money.add('0', ...paid.value.filter((p) => p.reference === card.value!.code).map((p) => p.amount))
    if (!back.value) typed.value = money.lower(open.value, money.subtract(card.value.balance, taken))
  } catch (error) {
    problem.value = (error as Error).message
  } finally {
    busy.value = false
  }
}
// ---- the card reader
/** The amount that is on the reader now. */
const reading = ref<string | null>(null)
const byHand = ref(false)
const hasReader = (m: Method | null) => !!m?.onReader && !!till.value?.reader && online.value
const onReader = computed(() => hasReader(chosen.value) && !byHand.value && !back.value)
/** For a return: the card that was used, so the money goes back there. */
const cardBack = ref<{ reference: string; left: string } | null>(null)
async function findCard(m: Method) {
  const line = bill.value.lines.find((l) => l.returnsLine)?.returnsLine
  if (!line) return
  const found = await ask<{ reference: string; left: string } | null>('GET', `/api/pos/sale-lines/${line}/card`).catch(() => null)
  if (!found || chosen.value !== m || paid.value.some((p) => p.reference === found.reference)) return
  cardBack.value = found
  reference.value = found.reference
  typed.value = money.lower(open.value, found.left)
}
function without() { cardBack.value = null; reference.value = ''; typed.value = '' }
const addCard = (p: CardPayment) => {
  const m = start.value!.methods.find((x) => x.id === p.methodId)
  paid.value.push({ methodId: p.methodId, name: m?.name ?? 'Card', kind: 'CARD', amount: money.round(p.amount, start.value!.company.decimals), received: null, reference: p.reference, onCard: p.id })
}
async function tookCard(p: CardPayment) {
  reading.value = null
  addCard(p)
  typed.value = ''
  if (settled.value) await send()
}
async function remove(i: number) {
  const p = paid.value[i]!
  problem.value = ''
  if (p.onCard) {
    busy.value = true
    try {
      await ask('POST', `/api/pos/card-payments/${p.onCard}/undo`)
    } catch (error) {
      problem.value = (error as Error).message
      return
    } finally {
      busy.value = false
    }
  }
  paid.value.splice(i, 1)
}
// The till may have been closed after the customer paid.
onMounted(async () => {
  if (back.value || !online.value || !start.value!.methods.some(hasReader)) return
  const before = await ask<CardPayment[]>('GET', `/api/pos/bills/${bill.value.key}/card-payments`).catch(() => [])
  before.filter((p) => p.state === 'PAID' && !paid.value.some((x) => x.onCard === p.id)).forEach(addCard)
  const waits = before.find((p) => p.state === 'WAITING')
  const m = start.value!.methods.find((x) => x.id === waits?.methodId)
  if (!waits || !m) return
  choose(m)
  reading.value = waits.amount
})

function choose(m: Method) {
  chosen.value = m
  byHand.value = false
  cardBack.value = null
  typed.value = back.value ? '' : m.kind === 'CREDIT' ? money.lower(open.value, bill.value.layaway?.paid ?? bill.value.customer!.credit) : m.kind === 'POINTS' ? money.lower(open.value, worth.value) : ''
  card.value = null
  reference.value = ''
  problem.value = ''
  if (back.value && hasReader(m)) void findCard(m)
}
// A deposit is used before anything else.
const credit = bill.value.layaway && Number(bill.value.layaway.paid) ? start.value!.methods.find((m) => m.kind === 'CREDIT' && !why(m)) : undefined
choose(credit ?? start.value!.methods.find((m) => !why(m)) ?? start.value!.methods[0]!)
/** Nothing typed means all of it. */
const given = computed(() => (typed.value.trim() ? money.typed(typed.value) : open.value))
const bad = computed(() => {
  if (given.value === null || money.compare(given.value, 0) <= 0) return 'Enter an amount.'
  if ((given.value.split('.')[1] ?? '').replace(/0+$/, '').length > start.value!.company.decimals) return 'This has too many digits after the point.'
  if (money.compare(given.value, open.value) > 0 && (back.value || chosen.value?.kind !== 'CASH')) return `Only ${amount(open.value)} is left.`
  return ''
})
const change = computed(() => (!bad.value && !back.value && chosen.value?.kind === 'CASH' && money.compare(given.value!, open.value) > 0 ? money.subtract(given.value!, open.value) : null))
function add() {
  const m = chosen.value!
  const part = money.lower(given.value!, open.value)
  paid.value.push({ methodId: m.id, name: m.name, kind: m.kind, amount: money.round(back.value ? money.negate(part) : part, start.value!.company.decimals), received: m.kind === 'CASH' && !back.value ? given.value : null, reference: reference.value.trim() || null })
  typed.value = ''
  reference.value = ''
  card.value = null
  cardBack.value = null
  // This is used up, so the rest is paid another way.
  if (!settled.value && !back.value && (m.kind === 'CREDIT' || m.kind === 'POINTS')) choose(start.value!.methods.find((x) => x.kind !== m.kind && !why(x)) ?? m)
}
async function send() {
  if (busy.value) return
  problem.value = ''
  if (tipBad.value) return (problem.value = 'Enter the tip as an amount.')
  if (!settled.value) {
    if (chosen.value?.kind === 'GIFT' && !card.value) return look()
    if (bad.value) return (problem.value = bad.value)
    if (cardBack.value && money.compare(given.value!, cardBack.value.left) > 0) return (problem.value = `Only ${amount(cardBack.value.left)} can still go back to this card.`)
    if (onReader.value) return (reading.value = money.round(given.value!, start.value!.company.decimals))
    add()
    if (!settled.value) return
  }
  busy.value = true
  try {
    emit('done', await finish(paid.value, tip.value && !money.isZero(tip.value) ? money.short(tip.value) : null))
  } catch (error) {
    problem.value = error instanceof Error ? error.message : 'Something went wrong.'
    // The card paid, whatever happened to the sale. The next try uses the same payment.
    if (!paid.value.at(-1)?.onCard) paid.value.pop()
  } finally {
    busy.value = false
  }
}
const icons: Record<Method['kind'], string> = { CASH: 'i-lucide-banknote', CARD: 'i-lucide-credit-card', WALLET: 'i-lucide-smartphone', ACCOUNT: 'i-lucide-notebook-pen', CREDIT: 'i-lucide-ticket', GIFT: 'i-lucide-gift', POINTS: 'i-lucide-star' }
const quick = computed(() => (chosen.value?.kind === 'CASH' && !back.value ? money.handedOver(open.value) : []))
</script>

<template>
  <ModalDialog :title="back ? 'Give money back' : 'Payment'" wide @close="reading || busy || emit('close')">
    <form class="grid gap-5 sm:grid-cols-[14rem_minmax(0,1fr)]" novalidate @submit.prevent="send">
      <div class="grid content-start gap-2 max-sm:grid-cols-2" role="group" aria-label="Ways to pay">
        <button v-for="m in start!.methods" :key="m.id" type="button" class="flex min-h-13 items-center gap-3 rounded-lg border px-3 text-left text-sm font-medium disabled:opacity-60" :class="chosen?.id === m.id ? 'border-brand bg-brand/8 text-brand' : 'border-line hover:bg-raised'" :aria-pressed="chosen?.id === m.id" :disabled="!!why(m) || settled || !!reading" @click="choose(m)">
          <UIcon :name="icons[m.kind]" class="size-5 shrink-0" /><span>{{ m.name }}<span v-if="why(m)" class="block text-xs font-normal text-quiet">{{ why(m) }}</span></span>
        </button>
      </div>
      <div class="min-w-0 space-y-4">
        <div class="rounded-xl bg-raised px-4 py-3">
          <p class="text-sm text-quiet">{{ back ? 'To give back' : 'To pay' }}</p>
          <p class="text-3xl font-semibold tabular-nums">{{ amount(back ? money.negate(sums.total) : due) }}</p>
          <ul v-if="paid.length" class="mt-2 space-y-1 border-t border-line pt-2 text-sm">
            <li v-for="(p, i) in paid" :key="i" class="flex items-center justify-between gap-2"><span>{{ p.name }} {{ p.reference }}</span><span class="flex items-center gap-1 tabular-nums">{{ amount(p.amount) }}<UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-x" :disabled="busy || !!reading" :aria-label="p.onCard ? `Give ${amount(p.amount)} back to the card` : `Remove ${p.name}`" @click="remove(i)" /></span></li>
            <li class="flex justify-between font-medium"><span>Left</span><span class="tabular-nums">{{ amount(open) }}</span></li>
          </ul>
        </div>
        <FormField v-if="start!.settings.tips && !back && !paid.length && !reading" v-slot="f" label="Tip">
          <div class="flex gap-2"><input :id="f.id" v-model="tipText" inputmode="decimal" autocomplete="off" class="input min-h-11 min-w-0 flex-1 text-right tabular-nums" placeholder="0" /><UButton v-for="p in [5, 10, 15]" :key="p" color="neutral" variant="outline" @click="share(p)">{{ p }}%</UButton></div>
        </FormField>
        <CardReader v-if="reading" :key="reading" :method="chosen!" :amount="reading" :known="paid.flatMap((p) => p.onCard ?? [])" @paid="tookCard" @stopped="reading = null" />
        <template v-else-if="!settled">
          <FormField v-if="chosen?.kind === 'GIFT'" v-slot="f" label="Code of the card" :help="card ? `${amount(card.balance)} left` : undefined"><input :id="f.id" v-model="reference" autocomplete="off" autocapitalize="characters" autofocus class="input min-h-12 text-lg tracking-wide uppercase" :readonly="!!card" :aria-describedby="f.describedby" /></FormField>
          <FormField v-if="chosen?.kind !== 'GIFT' || card" v-slot="f" :label="chosen?.kind === 'CASH' && !back ? 'Cash received' : 'Amount'" help="Leave it empty for the exact amount.">
            <input :id="f.id" v-model="typed" inputmode="decimal" autocomplete="off" autofocus class="input min-h-12 text-right text-xl tabular-nums" :placeholder="amount(open)" :aria-describedby="f.describedby" />
          </FormField>
          <div v-if="quick.length > 1" class="flex flex-wrap gap-2"><UButton v-for="q in quick" :key="q" color="neutral" variant="outline" size="lg" class="tabular-nums" @click="typed = q">{{ amount(q) }}</UButton></div>
          <p v-if="cardBack" class="text-sm">It goes back by itself to the card that was used. <button type="button" class="link" @click="without">Do it on a machine instead</button></p>
          <p v-else-if="hasReader(chosen) && !back" class="text-sm">{{ onReader ? 'The amount goes to the card reader.' : 'Take it on another machine, then finish here.' }} <button type="button" class="link" @click="byHand = !byHand">{{ onReader ? 'Use another machine' : 'Use the card reader' }}</button></p>
          <FormField v-if="chosen?.askReference && !onReader && !cardBack" v-slot="f" label="Number on the slip"><input :id="f.id" v-model="reference" autocomplete="off" class="input min-h-11" /></FormField>
        </template>
        <p v-if="change" class="flex items-baseline justify-between rounded-xl bg-success/10 px-4 py-3" aria-live="polite"><span class="text-sm">Change</span><span class="text-2xl font-semibold tabular-nums">{{ amount(change) }}</span></p>
        <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
        <UButton v-if="!reading" type="submit" size="xl" block :loading="busy">{{ !settled && onReader ? 'Send to the card reader' : !settled && chosen?.kind === 'GIFT' && !card ? 'Look at the card' : settled || !bad && money.compare(given!, open) >= 0 ? (back ? 'Finish the return' : 'Finish the sale') : 'Add this payment' }}</UButton>
      </div>
    </form>
  </ModalDialog>
</template>

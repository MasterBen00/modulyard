<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import * as money from './money'
import { amount as shown, ask, bill, shift } from './till'
import type { CardPayment, Method } from './types'

/**
 * Sends an amount to the card reader beside the till and waits until the customer paid.
 * @property known payments that are on the bill already; @property patience after so many seconds without a card it stops by itself
 */
const props = defineProps<{ method: Method; amount: string; known?: string[]; patience?: number }>()
const emit = defineEmits<{ paid: [payment: CardPayment]; stopped: [] }>()
const payment = ref<CardPayment | null>(null)
const problem = ref('')
const busy = ref(false)
const stuck = ref(false)
const began = Date.now()
let ended = false
let timer: ReturnType<typeof setTimeout> | undefined
/** The same for every try, so asking twice makes one payment. */
const key = crypto.randomUUID()

function take(p: CardPayment) {
  payment.value = p
  problem.value = ''
  if (ended) return
  if (p.state === 'PAID') {
    ended = true
    return emit('paid', p)
  }
  if (p.state === 'WAITING') wait()
}
function wait() {
  clearTimeout(timer)
  if (!ended) timer = setTimeout(look, 1500)
}
async function look() {
  if (busy.value) return wait()
  if (props.patience && Date.now() - began > props.patience * 1000) return stop()
  try {
    const p = await ask<CardPayment>('GET', `/api/pos/card-payments/${payment.value!.id}`)
    if (!busy.value) take(p)
  } catch (error) {
    // The customer may be paying right now, so it goes on asking.
    problem.value = (error as Error).message
    wait()
  }
}
async function step(work: () => Promise<CardPayment>) {
  clearTimeout(timer)
  problem.value = ''
  busy.value = true
  try {
    take(await work())
  } catch (error) {
    problem.value = (error as Error).message
    if (payment.value?.state === 'WAITING') wait()
  } finally {
    busy.value = false
  }
}
const begin = () => step(async () => {
  const before = (await ask<CardPayment[]>('GET', `/api/pos/bills/${bill.value.key}/card-payments`)).filter((p) => !props.known?.includes(p.id))
  const same = before.find((p) => p.methodId === props.method.id && money.compare(p.amount, props.amount) === 0)
  if (same) return same
  stuck.value = before.some((p) => p.state === 'PAID')
  if (stuck.value) throw new Error('A card paid another amount for this already. Ask a member of staff.')
  return ask<CardPayment>('POST', '/api/pos/card-payments', { key, billKey: bill.value.key, shiftId: shift.value!.id, methodId: props.method.id, amount: props.amount }, 40)
})
const again = () => (payment.value ? step(() => ask('POST', `/api/pos/card-payments/${payment.value!.id}/again`, undefined, 40)) : begin())
async function stop() {
  if (!payment.value) return leave()
  await step(() => ask('POST', `/api/pos/card-payments/${payment.value!.id}/cancel`, undefined, 40))
  if (payment.value.state === 'CANCELLED') leave()
}
function leave() {
  ended = true
  clearTimeout(timer)
  emit('stopped')
}
onMounted(begin)
onBeforeUnmount(() => { ended = true; clearTimeout(timer) })
</script>

<template>
  <section class="space-y-4 rounded-xl border border-line p-5 text-center" aria-label="Card reader">
    <UIcon :name="payment?.state === 'FAILED' ? 'i-lucide-circle-alert' : 'i-lucide-nfc'" class="mx-auto block size-12" :class="payment?.state === 'FAILED' ? 'text-bad' : 'text-brand'" />
    <div role="status">
      <p class="text-lg font-semibold">{{ payment?.state === 'FAILED' ? 'Not paid' : payment?.state === 'WAITING' ? `${shown(props.amount)} is on the card reader` : problem ? 'The card reader did not answer' : 'Asking the card reader' }}</p>
      <p v-if="payment?.state === 'FAILED'" class="mt-1 text-quiet">{{ payment.problem ?? 'The card reader did not say why.' }}</p>
      <p v-else-if="payment?.state === 'WAITING'" class="mt-1 text-quiet">Hold the card to it, or put the card in.</p>
    </div>
    <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
    <div class="flex flex-wrap justify-center gap-2">
      <UButton v-if="!stuck && (payment ? payment.state === 'FAILED' : problem)" type="button" size="lg" :loading="busy" @click="again">Try again</UButton>
      <UButton type="button" size="lg" color="neutral" variant="outline" :loading="busy && !!payment" :disabled="busy && !payment" @click="stop">{{ payment?.state === 'WAITING' ? 'Cancel' : 'Pay another way' }}</UButton>
    </div>
  </section>
</template>

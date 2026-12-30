<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoment, formatMoney } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import AskQuestions from './AskQuestions.vue'
import PickTickets from './PickTickets.vue'
import { inOrder, price, type Desk, type Pick, type Reply } from './kit'

/** Sells tickets on the phone, at the counter and at the door. */
const id = useRoute().params.id as string
const client = useQueryClient()
const router = useRouter()
const { data: d, error } = useQuery({ queryKey: ['events', 'desk', id], queryFn: () => get<Desk>(`/api/events/desk/${id}`), refetchInterval: 20_000 })
const picks = ref<Pick[]>([])
const answers = ref<Reply[]>([])
const v = ref({ name: '', email: '', phone: '', code: '', how: 'NOW', account: '', method: 'CASH', reference: '' })
watch(d, (x) => { if (x && !v.value.account) v.value.account = x.accounts[0]?.id ?? '' }, { immediate: true })
const kinds = computed(() => (d.value?.kinds ?? []).map((k) => ({ ...k, money: Number(k.price) ? formatMoney(k.price) : 'Free' })))
const sum = computed(() => price(kinds.value, picks.value, d.value?.fee ?? 0))
const names = computed(() => inOrder(kinds.value, picks.value))
watch(picks, () => { answers.value = answers.value.filter((a) => a.ticket === null || a.ticket < names.value.length) })
const form = useForm()
let request = crypto.randomUUID()
const said = (s: string) => s.trim() || null
async function sell() {
  const x = v.value
  let made = ''
  const pays = x.how === 'NOW' && sum.value.total > 0
  const ok = await form.submit(async () => {
    made = (await post<{ id: string }>(`/api/events/desk/${id}/sell`, { picks: picks.value, name: said(x.name), email: said(x.email), phone: said(x.phone), code: said(x.code), answers: answers.value, later: x.how === 'LATER', pay: pays ? { accountId: x.account || null, method: x.method, reference: said(x.reference), requestId: request } : null })).id
  })
  await client.invalidateQueries({ queryKey: ['events'] })
  if (!ok) return
  request = crypto.randomUUID()
  toast(x.how === 'HOLD' && sum.value.total ? 'The places are kept' : 'Sold')
  await router.push(`/r/events.booking/${made}`)
}
</script>

<template>
  <PageHeader title="Sell tickets" :note="d ? `${d.name}, ${formatMoment(d.startsAt)}` : ''" :back="{ to: '/events/on', title: 'What is on' }" />
  <p v-if="error && !d" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!d" class="h-96 rounded-xl" aria-label="Loading" />
  <p v-else-if="d.state === 'CANCELLED'" class="panel p-5 text-sm">This event was called off.</p>
  <form v-else class="grid grid-cols-1 items-start gap-4 text-sm lg:grid-cols-[minmax(0,1fr)_22rem]" novalidate @submit.prevent="sell">
    <div class="space-y-4">
      <section class="panel p-4 sm:p-5" aria-label="Tickets"><h2 class="mb-3 text-base font-semibold">Tickets</h2><PickTickets v-model="picks" :kinds :areas="d.areas" :most="200" /><p v-if="form.fields.value.picks" role="alert" class="mt-2 text-bad">{{ form.fields.value.picks }}</p></section>
      <section v-if="d.questions.length && names.length" class="panel space-y-4 p-4 sm:p-5" aria-label="Questions"><h2 class="text-base font-semibold">Questions</h2><AskQuestions v-model="answers" :questions="d.questions" :tickets="names" /><p v-if="form.fields.value.answers" role="alert" class="text-bad">{{ form.fields.value.answers }}</p></section>
    </div>
    <div class="panel space-y-4 p-4 sm:p-5">
      <div class="space-y-3"><h2 class="text-base font-semibold">Who buys</h2><TextField v-model="v.name" label="Name" maxlength="200" :error="form.fields.value.name" help="Not needed at the door." /><TextField v-model="v.email" label="Email" type="email" maxlength="200" :error="form.fields.value.email" help="The tickets are sent here." /><TextField v-model="v.phone" label="Phone" type="tel" maxlength="40" :error="form.fields.value.phone" /><TextField v-model="v.code" label="Discount code" maxlength="40" :error="form.fields.value.code" /></div>
      <fieldset v-if="sum.total" class="space-y-2 border-t border-line pt-4"><legend class="sr-only">Payment</legend><label class="flex items-center gap-2"><input v-model="v.how" type="radio" value="NOW">Paid now</label><label class="flex items-center gap-2"><input v-model="v.how" type="radio" value="HOLD">Keep the places until it is paid</label><label class="flex items-center gap-2"><input v-model="v.how" type="radio" value="LATER">Give the tickets now, pay later</label>
        <template v-if="v.how === 'NOW'"><FormField v-slot="x" label="How" :error="form.fields.value.method"><select :id="x.id" v-model="v.method" class="input"><option value="CASH">Cash</option><option value="CARD">Card</option><option value="BANK">Bank transfer</option><option value="WALLET">Mobile wallet</option><option value="OTHER">Other</option></select></FormField><FormField v-slot="x" label="Into" :error="form.fields.value.accountId"><select :id="x.id" v-model="v.account" class="input"><option v-for="a in d.accounts" :key="a.id" :value="a.id">{{ a.name }}</option></select></FormField></template></fieldset>
      <dl class="space-y-1 border-t border-line pt-4"><div v-if="sum.fee" class="flex justify-between"><dt class="text-quiet">Booking fee</dt><dd class="tabular-nums">{{ formatMoney(sum.fee) }}</dd></div><div class="flex justify-between text-base font-semibold"><dt>Together</dt><dd class="tabular-nums">{{ formatMoney(sum.total) }}</dd></div></dl>
      <p v-if="v.code.trim()" class="text-quiet">The code is taken off when you sell.</p>
      <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" size="lg" block :loading="form.busy.value" :disabled="!names.length">{{ !names.length ? 'Choose tickets' : v.how === 'HOLD' && sum.total ? 'Keep them' : 'Sell' }}</UButton>
    </div>
  </form>
</template>

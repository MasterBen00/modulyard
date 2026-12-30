<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoment, formatMoney, formatNumber, today } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import BookCourier from './BookCourier.vue'
import { count, typed, useRefresh } from './stops'

/** Gives a job to a courier company: which one is best, who has it, and how it ended. */
interface Offer { id: string; name: string; price: string | null; how: string; days: string; measured: boolean; arrived: number | null; parcels: number; good: string[]; problem: string | null }
interface Trip { id: string; name: string; phone: string | null; number: string | null; link: string | null; price: string; sentOn: string; state: 'OUT' | 'DONE' | 'BACK'; endedOn: string | null; why: string | null; cash: string; booked: 'ASKED' | 'BOOKED' | 'CANCELLING' | null; service: string | null; label: boolean; heard: string | null; heardAt: string | null; problem: boolean }
interface View { trips: Trip[]; offers: Offer[]; ownDay: string | null; canPlan: boolean; canBook: boolean }
const props = defineProps<{ job: string; version: number; cashDue: string }>()
const refresh = useRefresh()
const form = useForm()
const { data } = useQuery({ queryKey: computed(() => ['delivery', 'couriers', props.job, props.version]), queryFn: () => get<View>(`/api/delivery/jobs/${props.job}/couriers`), refetchInterval: (q) => (q.state.data?.trips.some((t) => t.state === 'OUT' && (t.booked === 'ASKED' || t.booked === 'CANCELLING')) ? 3000 : false) })
// The job itself changes when the service has answered.
watch(() => data.value?.trips.map((t) => `${t.id}${t.state}${t.booked}`).join(), (now, before) => { if (before !== undefined && now !== before) refresh() })
const dialog = ref<'give' | 'end' | 'book' | ''>('')
const chosen = ref('')
const given = ref({ number: '', price: '' })
const end = ref({ arrived: true, on: today(), why: '', cash: '', price: '' })
const now = computed(() => data.value?.trips.find((t) => t.state === 'OUT'))
function choose(o: Offer) { chosen.value = o.id; given.value.price = o.price ?? '' }
function start() { const o = data.value!.offers.find((o) => !o.problem); given.value.number = ''; if (o) choose(o); dialog.value = 'give' }
function finish() { end.value = { arrived: true, on: today(), why: '', cash: Number(props.cashDue) ? props.cashDue : '', price: now.value!.price }; dialog.value = 'end' }
async function send(path: string, body: object, done: string) {
  if (!(await form.submit(() => post(`/api/delivery/jobs/${props.job}/${path}`, body)))) return
  toast(done)
  dialog.value = ''
  await refresh()
}
const give = () => send('courier', { courier: chosen.value || null, number: given.value.number || null, price: typed(given.value.price) || null }, 'Given to the courier')
const booking = (step: 'look' | 'cancel', done: string) => send(`courier-booking/${step}`, {}, done)
const ended = () => send('courier-result', { arrived: end.value.arrived, on: end.value.on || null, why: end.value.why || null, cash: typed(end.value.cash) || null, price: typed(end.value.price) || null }, 'Saved')
</script>

<template>
  <section v-if="data && (data.trips.length || data.offers.length || data.canBook)" class="panel p-4 text-sm" aria-label="Courier">
    <h2 class="font-semibold">Courier</h2>
    <div v-for="t in data.trips" :key="t.id" class="mt-2">
      <p class="flex justify-between gap-3"><span class="font-medium">{{ t.name }}</span><span class="tabular-nums">{{ formatMoney(t.price) }}</span></p>
      <p class="text-quiet">{{ t.state === 'OUT' ? `Has it since ${formatDate(t.sentOn)}` : t.state === 'DONE' ? `Delivered on ${formatDate(t.endedOn!)}` : `Came back on ${formatDate(t.endedOn!)}: ${t.why}` }}</p>
      <p v-if="t.number"><a v-if="t.link" class="link" :href="t.link" target="_blank" rel="noreferrer">{{ t.number }}</a><template v-else>{{ t.number }}</template></p>
      <p v-if="t.service" class="text-quiet">{{ t.service }}</p>
      <template v-if="t.state === 'OUT' && t.booked">
        <p v-if="t.booked !== 'BOOKED'" role="status">{{ t.booked === 'ASKED' ? 'Waiting for the label.' : 'Asked to cancel the label.' }}</p>
        <p v-if="t.heard" :class="t.problem ? 'text-bad' : ''">{{ t.heard }}<span class="text-quiet">, {{ formatMoment(t.heardAt!) }}</span></p>
        <div v-if="data.canPlan && t.booked === 'BOOKED'" class="mt-2 flex flex-wrap gap-x-4 gap-y-1">
          <a v-if="t.label" class="link" :href="`/api/delivery/jobs/${job}/courier-label`" target="_blank" rel="noreferrer">Print the label</a>
          <button type="button" class="link" :disabled="form.busy.value" @click="booking('look', 'Asked the courier')">Ask how it is doing</button>
          <button type="button" class="link" :disabled="form.busy.value" @click="booking('cancel', 'Asked to cancel')">Cancel the label</button>
        </div>
      </template>
    </div>
    <p v-if="form.problem.value && !dialog" role="alert" class="mt-2 text-bad">{{ form.problem.value }}</p>
    <UButton v-if="now && data.canPlan" class="mt-3" icon="i-lucide-flag" @click="finish">Say how it ended</UButton>
    <UButton v-if="data.offers.length" class="mt-3" color="neutral" variant="outline" icon="i-lucide-scale" @click="start">Compare couriers</UButton>
    <UButton v-if="data.canBook" class="mt-3" :class="data.offers.length && 'ml-2'" icon="i-lucide-tag" @click="dialog = 'book'">Book with a label</UButton>
  </section>
  <BookCourier v-if="dialog === 'book'" :job @close="dialog = ''" />
  <ModalDialog v-if="dialog === 'give' && data" title="Give to a courier" wide @close="dialog = ''">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="give">
      <p v-if="data.ownDay" class="text-quiet">Your own drivers have room from {{ formatDate(data.ownDay) }}.</p>
      <div role="radiogroup" aria-label="Courier" class="space-y-2">
        <label v-for="o in data.offers" :key="o.id" class="flex items-start gap-3 rounded-xl border p-3" :class="[chosen === o.id ? 'border-brand ring-1 ring-brand' : 'border-line', o.problem && 'opacity-60']">
          <input type="radio" name="courier" class="mt-1" :value="o.id" :checked="chosen === o.id" :disabled="!!o.problem" @change="choose(o)" />
          <span class="min-w-0 flex-1"><span class="flex flex-wrap items-center gap-2"><span class="font-medium">{{ o.name }}</span><UBadge v-for="g in o.good" :key="g" size="sm" color="success" variant="subtle" class="rounded-full">{{ g }}</UBadge></span>
            <span class="block text-quiet">{{ o.problem ?? o.how }}</span>
            <span class="block text-quiet">{{ o.measured ? `Took ${formatNumber(o.days)} days on average` : `Usually ${count(Number(o.days), 'day')}` }}. {{ o.arrived === null ? 'Too few parcels to judge.' : `${o.arrived}% of ${o.parcels} parcels arrived.` }}</span></span>
          <span class="shrink-0 font-semibold tabular-nums">{{ o.price === null ? '' : formatMoney(o.price) }}</span>
        </label>
      </div>
      <div class="grid gap-4 sm:grid-cols-2"><TextField v-model="given.number" label="Their number for the parcel" :error="form.fields.value.number" /><TextField v-model="given.price" label="Price" inputmode="decimal" :error="form.fields.value.price" /></div>
      <p v-if="form.problem.value && !form.fields.value.price && !form.fields.value.number" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Give the parcel</UButton>
    </form>
  </ModalDialog>
  <ModalDialog v-if="dialog === 'end' && now" :title="`How it ended at ${now.name}`" @close="dialog = ''">
    <form class="space-y-4" novalidate @submit.prevent="ended">
      <div class="flex gap-4 text-sm"><label class="flex items-center gap-2"><input v-model="end.arrived" type="radio" name="arrived" :value="true" />Delivered</label><label class="flex items-center gap-2"><input v-model="end.arrived" type="radio" name="arrived" :value="false" />It came back</label></div>
      <FormField v-slot="x" label="On" :error="form.fields.value.on"><input :id="x.id" v-model="end.on" type="date" class="input" /></FormField>
      <TextField v-if="!end.arrived" v-model="end.why" label="Why" :error="form.fields.value.why" />
      <TextField v-else-if="Number(cashDue)" v-model="end.cash" label="Cash they collected" inputmode="decimal" :error="form.fields.value.cash" />
      <TextField v-model="end.price" label="What they charge" inputmode="decimal" :error="form.fields.value.price" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Save</UButton>
    </form>
  </ModalDialog>
</template>

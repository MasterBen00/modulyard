<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoment, formatMoney } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import ColdPanel from './ColdPanel.vue'
import AssignDialog from './AssignDialog.vue'
import CourierPanel from './CourierPanel.vue'
import { clock, count, typed, useRefresh } from './stops'
import type { CashEntry } from './types'

/** What happened to a job: where the parcel is, why it is late, the proof, and the link for the customer. */
interface View {
  state: string; events: { kind: string; text: string; at: string; savedAt: string; person: string | null; late: boolean }[]
  delay: { minutes: number; finished: boolean; due: string; at: string | null; summary: string; causes: { minutes: number; text: string }[] } | null
  attempts: { result: 'DONE' | 'FAILED'; reason: string | null; note: string | null; receivedBy: string | null; at: string; driver: string; proofs: { id: string; kind: string; picture: boolean }[] }[]
  parcels: { code: string; place: 'DEPOT' | 'DRIVER' | 'COURIER' | 'CUSTOMER' | 'MOVING' | 'LOST'; driver: string | null }[]; warnings: string[]; charge: string | null; eta: string | null; track: string | null; code: string | null
  canEdit: boolean; canPlan: boolean; canCorrect: boolean; sourceType: string | null; sourceId: string | null; cash: CashEntry[]
}
const props = defineProps<{ type: RecordType; record: Rec }>()
const refresh = useRefresh()
const form = useForm()
const { data, error } = useQuery({ queryKey: computed(() => ['delivery', 'job', props.record.id, props.record.version]), queryFn: () => get<View>(`/api/delivery/jobs/${props.record.id}`), refetchInterval: 60_000 })
const route = useRoute()
const evidence = ref<HTMLElement | null>(null)
watch([() => route.hash, evidence], ([hash, section]) => {
  if (hash === '#delivery-proof') section?.focus()
}, { flush: 'post', immediate: true })
const v = computed(() => props.record.values as Record<string, string>)
const dialog = ref<'assign' | 'cash' | ''>('')
const places = { DEPOT: 'At the depot', DRIVER: 'With', COURIER: 'With the courier', CUSTOMER: 'At the customer', MOVING: 'On the way to', LOST: 'Missing, last seen at' }
const proofs: Record<string, string> = { CODE: 'The customer gave the right code', BARCODE: 'Every parcel was scanned' }
const long = (minutes: number) => (minutes < 90 ? count(minutes, 'minute') : minutes < 2880 ? count(Math.round(minutes / 60), 'hour') : count(Math.round(minutes / 1440), 'day'))
const icons: Record<string, string> = { MADE: 'i-lucide-package-plus', PLANNED: 'i-lucide-user-round-check', OUT: 'i-lucide-truck', ARRIVED: 'i-lucide-map-pin', DONE: 'i-lucide-check', FAILED: 'i-lucide-x', TOLD: 'i-lucide-mail', DEPOT: 'i-lucide-warehouse', CASH: 'i-lucide-banknote' }
const copy = () => attempt(() => navigator.clipboard.writeText(data.value!.track!), 'Copied')
const busy = ref(false)
async function tell() {
  busy.value = true
  await attempt(() => post(`/api/delivery/jobs/${props.record.id}/tell`), 'Sent')
  await refresh()
  busy.value = false
}
const right = ref({ amount: '', why: '' })
async function correct() {
  if (!(await form.submit(() => post(`/api/delivery/jobs/${props.record.id}/cash`, { amount: typed(right.value.amount), why: right.value.why })))) return
  toast('Corrected')
  dialog.value = ''
  await refresh()
}
const openToPlan = computed(() => data.value?.canPlan && !(props.record.values.courierId && data.value.state === 'OUT') && !props.record.archived && ['NEW', 'PLANNED', 'FAILED', 'OUT'].includes(data.value.state))
</script>

<template>
  <p v-if="error" role="alert" class="panel p-4 text-sm text-bad">{{ error.message }}</p>
  <template v-else-if="data">
    <section v-if="data.delay" class="panel p-4 text-sm" aria-label="Why it is late">
      <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-clock" class="size-4 text-bad" />{{ data.delay.finished ? `${long(data.delay.minutes)} late` : data.delay.at ? `Will be ${long(data.delay.minutes)} late` : `Late by ${long(data.delay.minutes)}` }}</h2>
      <p class="mt-1">{{ data.delay.summary }}</p>
      <ul v-if="data.delay.causes.length > 1" class="mt-2 list-disc space-y-1 pl-4 text-quiet"><li v-for="c in data.delay.causes.slice(1)" :key="c.text">{{ c.text }}</li></ul>
      <p class="mt-2 text-quiet">Promised before {{ formatMoment(data.delay.due) }}.</p>
    </section>
    <section class="panel p-4 text-sm" aria-label="Where it is">
      <div class="flex items-center justify-between gap-3"><h2 class="font-semibold">{{ data.parcels.length === 1 ? 'Parcel' : 'Parcels' }}</h2><RouterLink :to="`/delivery/labels?job=${record.id}`" class="link">Labels</RouterLink></div>
      <ul class="mt-2 space-y-1"><li v-for="p in data.parcels" :key="p.code" class="flex justify-between gap-3"><span class="tabular-nums">{{ p.code }}</span><span class="text-right text-quiet">{{ p.place === 'DEPOT' && p.driver ? 'At' : places[p.place] }}{{ p.driver ? ` ${p.driver}` : '' }}</span></li></ul>
      <p v-if="data.eta" class="mt-3">Expected around <span class="font-medium">{{ clock(data.eta) }}</span></p>
      <p v-for="w in data.warnings" :key="w" class="mt-2 flex gap-1.5"><UIcon name="i-lucide-triangle-alert" class="mt-0.5 size-4 shrink-0 text-warning" />{{ w }}</p>
      <p v-if="data.charge" class="mt-2 text-quiet">{{ data.charge }}</p>
      <div v-if="openToPlan" class="mt-3 flex flex-wrap gap-2"><UButton icon="i-lucide-user-round-check" :color="v.driverId ? 'neutral' : 'primary'" :variant="v.driverId ? 'outline' : 'solid'" @click="dialog = 'assign'">{{ v.driverId ? 'Give to another driver' : 'Give to a driver' }}</UButton><UButton color="neutral" variant="outline" icon="i-lucide-map" :to="`/delivery/board?day=${v.date}`">Board</UButton></div>
      <p v-if="data.sourceId" class="mt-3"><RouterLink class="link" :to="`/r/${data.sourceType}/${data.sourceId}`">Open {{ v.sourceNumber }}</RouterLink></p>
    </section>
    <CourierPanel :job="record.id" :version="record.version" :cash-due="v.cashDue ?? '0'" />
    <ColdPanel :job="record.id" :version="record.version" />
    <section v-if="data.attempts.length" id="delivery-proof" ref="evidence" tabindex="-1" class="panel p-4 text-sm" aria-label="At the door">
      <h2 class="font-semibold">At the door</h2>
      <div v-for="a in data.attempts" :key="a.at" class="mt-3 border-t border-line pt-3 first-of-type:border-0 first-of-type:pt-0">
        <p class="font-medium" :class="a.result === 'FAILED' && 'text-bad'">{{ a.result === 'DONE' ? 'Done' : a.reason }}</p><p class="text-quiet">{{ a.driver }}, {{ formatMoment(a.at) }}</p>
        <p v-if="a.receivedBy">Received by {{ a.receivedBy }}</p><p v-if="a.note">{{ a.note }}</p>
        <p v-for="p in a.proofs.filter((p) => !p.picture)" :key="p.id" class="mt-1 flex items-center gap-1.5"><UIcon name="i-lucide-circle-check" class="size-4 shrink-0 text-success" />{{ proofs[p.kind] }}</p>
        <div v-if="a.proofs.some((p) => p.picture)" class="mt-2 flex flex-wrap gap-2"><a v-for="p in a.proofs.filter((p) => p.picture)" :key="p.id" :href="`/api/delivery/proofs/${p.id}`" target="_blank" rel="noreferrer" :aria-label="p.kind === 'PHOTO' ? 'Open the photo' : 'Open the signature'"><img :src="`/api/delivery/proofs/${p.id}`" :alt="p.kind === 'PHOTO' ? 'Photo at the door' : 'Signature'" class="h-20 max-w-40 rounded-lg border border-line bg-white object-contain" /></a></div>
      </div>
      <div v-if="Number(v.cashCollected) || data.cash.length" class="mt-3 border-t border-line pt-3"><p class="flex justify-between"><span class="text-quiet">Cash collected</span><span class="font-medium tabular-nums">{{ formatMoney(v.cashCollected) }}</span></p><p v-for="c in data.cash.filter((c) => c.why)" :key="c.id" class="text-quiet">{{ Number(c.amount) > 0 ? '+' : '' }}{{ formatMoney(c.amount) }}: {{ c.why }}</p></div>
      <UButton v-if="data.canCorrect" class="mt-3" color="neutral" variant="outline" size="sm" @click="right = { amount: v.cashCollected!, why: '' }; dialog = 'cash'">Correct the cash</UButton>
    </section>
    <section class="panel p-4 text-sm" aria-label="Timeline">
      <h2 class="font-semibold">Timeline</h2>
      <ol class="mt-3 space-y-3"><li v-for="(e, i) in [...data.events].reverse()" :key="i" class="flex gap-2.5"><UIcon :name="icons[e.kind] ?? 'i-lucide-dot'" class="mt-0.5 size-4 shrink-0" :class="e.kind === 'FAILED' ? 'text-bad' : e.kind === 'DONE' ? 'text-success' : 'text-quiet'" /><div class="min-w-0"><p class="break-words">{{ e.text }}</p><p class="text-xs text-quiet">{{ formatMoment(e.at) }}{{ e.person ? `, ${e.person}` : '' }}{{ e.late ? `. Saved at ${formatMoment(e.savedAt)}` : '' }}</p></div></li></ol>
    </section>
    <section v-if="data.track && v.kind !== 'TRANSFER'" class="panel space-y-3 p-4 text-sm" aria-label="Link for the customer">
      <h2 class="font-semibold">Link for the customer</h2>
      <p class="text-quiet">It shows this parcel only: its state, the expected time and the first name of the driver.</p>
      <div class="flex gap-2"><input class="input min-w-0" readonly :value="data.track" aria-label="Link for the customer" @focus="($event.target as HTMLInputElement).select()" /><UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy</UButton></div>
      <p v-if="data.code">Code for the door: <span class="font-semibold tracking-widest">{{ data.code }}</span>. The customer gets it when the driver leaves. Drivers cannot see it.</p>
      <UButton v-if="v.email" color="neutral" variant="outline" icon="i-lucide-send" :loading="busy" @click="tell">Email the link</UButton>
    </section>
  </template>
  <AssignDialog v-if="dialog === 'assign'" :jobs="[{ id: record.id, number: v.number!, recipient: v.recipient! }]" :date="v.date!" :out="data?.state === 'OUT'" @close="dialog = ''" />
  <ModalDialog v-if="dialog === 'cash'" title="Correct the cash" @close="dialog = ''">
    <form class="space-y-4" novalidate @submit.prevent="correct">
      <p class="text-sm text-quiet">Nothing is erased. A second line brings the driver's cash to the right amount.</p>
      <TextField v-model="right.amount" label="Cash that was really collected" required inputmode="decimal" :error="form.fields.value.amount" />
      <FormField v-slot="x" label="What went wrong" required :error="form.fields.value.why"><textarea :id="x.id" v-model="right.why" class="input min-h-16" maxlength="500" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Correct</UButton>
    </form>
  </ModalDialog>
</template>

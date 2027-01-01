<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post, put } from '../../core/api'
import { formatDate, formatMoment, formatMoney, formatNumber, today } from '../../core/format'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import PageProblem from '../../core/ui/PageProblem.vue'
import { attempt } from '../../core/ui/toast'
import RunningBill from '../accounting/RunningBill.vue'
import GiveDialog from './GiveDialog.vue'
import MedicineLabels from './MedicineLabels.vue'
import { FINDINGS, STATES, age, many, plain, short, typed, type FillLine, type FillView } from './kit'

/** The bench: take the medicines from the shelf, look at what the checks found, print the labels, and hand it out. */
const id = useRoute().params.id as string
const path = `/api/pharmacy/fills/${id}`
const client = useQueryClient()
const { data: f, error } = useQuery({ queryKey: ['pharmacy', 'fill', id], queryFn: () => get<FillView>(path) })
const refresh = () => Promise.all(['pharmacy', 'record', 'list', 'side'].map((k) => client.invalidateQueries({ queryKey: [k] })))
const open = computed(() => f.value?.state === 'PREPARING')
const works = computed(() => open.value && can('pharmacy.fill.edit'))
const missing = computed(() => (open.value && f.value ? short(f.value.lines) : []))
const answers = ref<Record<string, string>>({})
const editing = ref<string | null>(null)
const giving = ref(false)
const run = (work: () => Promise<unknown>, done?: string) => attempt(async () => { try { await work() } finally { await refresh() } }, done)
const act = (action: string, done: string) => run(() => post(`/api/records/pharmacy.fill/${id}/actions/${action}`), done)
const change = (l: FillLine, values: Record<string, unknown>) => run(() => put(`${path}/lines`, [{ id: l.id, ...values }]))
function amount(l: FillLine, event: Event, name: 'quantity' | 'price') {
  const input = event.target as HTMLInputElement
  const n = typed(input.value)
  if (n === null || n < 0) { input.value = plain(l[name]); return }
  return change(l, { [name]: n })
}
const batch = (l: FillLine, number: string, on: boolean) => change(l, { lots: on ? [...l.lots, number] : l.lots.filter((x) => x !== number) })
const answer = (finding: string) => run(async () => { await post(`${path}/findings/${finding}`, { text: answers.value[finding] ?? '' }); editing.value = null })
const print = () => window.print()
</script>

<template>
  <PageProblem v-if="error && !f" :text="error.message" />
  <USkeleton v-else-if="!f" class="h-96 rounded-xl" aria-label="Loading" />
  <template v-else>
    <PageHeader :title="f.patient" :note="[f.number, f.bornOn ? `born on ${formatDate(f.bornOn)}, ${age(f.bornOn, today())} years` : 'day of birth not known'].join(', ')" :back="{ to: '/pharmacy/counter', title: 'Counter' }"><UButton color="neutral" variant="outline" icon="i-lucide-printer" @click="print">Print labels</UButton></PageHeader>
    <div class="grid grid-cols-1 items-start gap-4 text-sm lg:grid-cols-[minmax(0,1fr)_20rem]">
      <div class="space-y-4">
        <section class="panel p-4" aria-label="Medicines"><h2 class="font-semibold">Medicines</h2>
          <ol class="divide-y divide-line"><li v-for="l in f.lines" :key="l.id" class="space-y-3 py-4 last:pb-0">
            <div class="flex flex-wrap items-start justify-between gap-x-4 gap-y-2"><div class="min-w-0"><h3 class="text-base font-medium">{{ l.name }}</h3><p>{{ l.dose }}<template v-if="l.days">, for {{ many(l.days, 'day') }}</template></p><p class="text-quiet">{{ [l.form, l.strength, l.place && `lies in ${l.place}`].filter(Boolean).join(', ') }}</p></div>
              <div v-if="works" class="flex items-end gap-3"><label class="w-24"><span class="mb-1 block text-quiet">Quantity</span><input class="input text-right" inputmode="decimal" :aria-label="`Quantity of ${l.name}`" :value="plain(l.quantity)" @change="amount(l, $event, 'quantity')"></label><label v-if="f.canPrice" class="w-24"><span class="mb-1 block text-quiet">Price of one</span><input class="input text-right" inputmode="decimal" :aria-label="`Price of ${l.name}`" :value="plain(l.price)" @change="amount(l, $event, 'price')"></label></div>
              <p v-else class="text-right"><span class="text-base font-medium">{{ formatNumber(l.quantity) }}</span></p></div>
            <p v-if="l.free !== null || l.cold || l.controlled" class="flex flex-wrap gap-2 text-xs"><span v-if="l.free !== null" class="rounded-full px-2.5 py-1" :class="missing.includes(l.medicine) ? 'bg-error/10 text-bad' : 'border border-line'">{{ formatNumber(l.free) }} on the shelf</span><span v-if="l.cold" class="rounded-full border border-line px-2.5 py-1">Keep cold</span><span v-if="l.controlled" class="rounded-full border border-line px-2.5 py-1">Controlled</span></p>
            <label v-if="works && l.same.length" class="block max-w-sm"><span class="mb-1 block text-quiet">The same medicine of another maker</span><select class="input" :aria-label="`Instead of ${l.name}`" :value="l.medicine" @change="change(l, { medicine: ($event.target as HTMLSelectElement).value })"><option v-for="s in l.same" :key="s.id" :value="s.id">{{ s.name }}</option></select></label>
            <fieldset v-if="works && l.batches.length"><legend class="mb-1 text-quiet">Batch. Choose none, and those that expire first are taken</legend><div class="flex flex-wrap gap-x-5 gap-y-2"><label v-for="x in l.batches" :key="x.number" class="flex items-center gap-2"><input type="checkbox" :checked="l.lots.includes(x.number)" @change="batch(l, x.number, ($event.target as HTMLInputElement).checked)">{{ x.number }}<span class="text-quiet">{{ x.expiresOn ? `until ${formatDate(x.expiresOn)}, ` : '' }}{{ formatNumber(x.free) }} there</span></label></div></fieldset>
            <p v-else-if="l.lots.length" class="text-quiet">Batch {{ l.lots.join(', ') }}</p>
            <p v-if="l.leaflet"><a :href="`/api/files/${l.leaflet}`" target="_blank" rel="noopener" class="link">Leaflet</a></p>
          </li></ol></section>

        <section class="panel p-4" aria-label="What the checks found"><h2 class="font-semibold">What the checks found</h2>
          <p v-if="!f.findings.all" class="mt-2 flex items-center gap-2 text-quiet"><UIcon name="i-lucide-check" class="size-4 text-success" />Nothing, compared with what is written down about this patient and these medicines.</p>
          <p v-else-if="!f.findings.list.length" class="mt-2">{{ many(f.findings.all, 'finding') }}{{ f.findings.serious ? ', and at least one is serious' : '' }}. The pharmacist reads and answers them.</p>
          <ul v-else class="mt-3 space-y-3"><li v-for="x in f.findings.list" :key="x.id" class="rounded-md border p-3" :class="x.answer ? 'border-line' : x.serious ? 'border-(--ui-error)' : 'border-(--ui-warning)'">
            <p class="flex items-center gap-2 font-medium" :class="x.serious && !x.answer && 'text-bad'"><UIcon :name="x.answer ? 'i-lucide-check' : x.serious ? 'i-lucide-octagon-alert' : 'i-lucide-triangle-alert'" class="size-4 shrink-0" />{{ FINDINGS[x.kind] ?? x.kind }}</p><p class="mt-1">{{ x.text }}</p>
            <p v-if="x.answer && editing !== x.id" class="mt-2 text-quiet">{{ x.answer }} ({{ x.answeredBy }}, {{ formatMoment(x.answeredAt) }}) <button v-if="open" type="button" class="link" @click="answers[x.id] = x.answer; editing = x.id">Change</button></p>
            <form v-else-if="open" class="mt-3 flex flex-wrap items-start gap-2" @submit.prevent="answer(x.id)"><input v-model="answers[x.id]" class="input min-w-0 flex-1 basis-60" maxlength="1000" :aria-label="`Decision about: ${x.text}`" placeholder="What you decided, and why"><UButton type="submit" color="neutral" variant="outline">Save</UButton></form></li></ul>
          <button v-if="works" type="button" class="link mt-3" @click="run(() => post(`${path}/look`), 'Checked again')">Check again</button></section>
        <RunningBill v-if="f.state !== 'PREPARING' && can('accounting.payment.view')" :id="f.id" type="pharmacy.fill" title="What the patient pays" empty="The patient pays nothing." />
      </div>

      <aside class="space-y-4">
        <section class="panel space-y-3 p-4" aria-label="Next step"><h2 class="text-base font-semibold">{{ STATES[f.state] }}</h2>
          <template v-if="f.state === 'PREPARING'"><p v-if="missing.length" class="text-bad">There is not enough on the shelf.</p><p v-else-if="f.findings.open" class="text-quiet">{{ many(f.findings.open, 'finding needs', 'findings need') }} an answer first.</p>
            <UButton v-if="f.canCheck" block size="lg" :disabled="f.findings.open > 0" @click="act('check', 'It lies ready, and the patient hears about it')">Everything is right</UButton><p v-else class="text-quiet">The pharmacist checks it next.</p></template>
          <template v-else-if="f.state === 'READY'"><p v-if="Number(f.toPay)">{{ formatMoney(f.toPay) }} is still to pay.</p><p v-if="f.controlled">Ask who collects it to show who they are.</p>
            <UButton v-if="f.canGive && (!f.controlled || f.canCheck)" block size="lg" @click="giving = true">Hand it out</UButton><p v-else-if="f.canGive" class="text-quiet">The pharmacist hands out controlled medicines.</p><UButton v-if="f.canCheck" block color="neutral" variant="outline" @click="act('open', 'The goods are back on the shelf')">Open it again</UButton></template>
          <p v-else-if="f.state === 'GIVEN'">To {{ f.givenTo }}, {{ formatMoment(f.givenAt) }}</p></section>
        <section class="panel space-y-2 p-4" aria-label="Details"><p><RouterLink :to="`/r/pharmacy.patient/${f.patientId}`" class="link">{{ f.patient }}</RouterLink></p><p><RouterLink :to="`/r/pharmacy.prescription/${f.prescriptionId}`" class="link">{{ f.prescription }}</RouterLink> of {{ f.doctor }}</p>
          <dl class="grid grid-cols-[1fr_auto] gap-1 border-t border-line pt-2 tabular-nums"><dt>Price</dt><dd class="text-right">{{ formatMoney(f.total) }}</dd><template v-if="f.plan"><dt>{{ f.plan }} pays</dt><dd class="text-right">{{ formatMoney(f.planPays) }}</dd></template><dt class="font-semibold">The patient pays</dt><dd class="text-right font-semibold">{{ formatMoney(f.patientPays) }}</dd></dl><p><RouterLink :to="`/r/pharmacy.fill/${f.id}`" class="link">Open the form</RouterLink></p></section>
      </aside>
    </div>
    <GiveDialog v-if="giving" :fill="f" @close="giving = false" @done="giving = false; refresh()" />
    <MedicineLabels :fill="f" />
  </template>
</template>

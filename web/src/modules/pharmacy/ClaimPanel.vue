<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** What is on a claim, and what the insurer did not want to pay. */
interface Line { fill: string; number: string; date: string; patient: string; member: string | null; prescription: string; total: string; amount: string; refusedWhy: string | null }
const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const path = `/api/pharmacy/claims/${props.record.id}`
const { data: lines } = useQuery({ queryKey: ['side', 'pharmacy.claim', props.record.id], queryFn: () => get<Line[]>(path) })
const refusing = ref<Line | null>(null)
const why = ref('')
const patientPays = ref(true)
const form = useForm()
const show = (l: Line) => { form.problem.value = ''; form.fields.value = {}; why.value = ''; refusing.value = l }
async function refuse() {
  if (!(await form.submit(() => post(`${path}/refuse`, { fill: refusing.value!.fill, why: why.value, patientPays: patientPays.value })))) return
  toast('Saved')
  refusing.value = null
  await Promise.all(['record', 'list', 'side'].map((k) => client.invalidateQueries({ queryKey: [k] })))
}
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="On this claim"><h2 class="font-semibold">On this claim</h2><p v-if="lines && !lines.length" class="mt-2 text-quiet">Nothing.</p>
    <ul class="mt-2 divide-y divide-line"><li v-for="l in lines" :key="l.fill" class="py-2.5"><p class="flex justify-between gap-3"><RouterLink :to="`/pharmacy/bench/${l.fill}`" class="link">{{ l.number }}</RouterLink><span class="tabular-nums" :class="l.refusedWhy && 'line-through'">{{ formatMoney(l.amount) }}</span></p><p class="text-quiet">{{ [l.patient, l.member, formatDate(l.date)].filter(Boolean).join(', ') }}</p>
      <p v-if="l.refusedWhy" class="text-bad">Not paid: {{ l.refusedWhy }}</p><button v-else-if="type.canEdit && record.values.state !== 'CANCELLED' && !record.archived" type="button" class="link" :aria-label="`The insurer refused it: ${l.number}`" @click="show(l)">The insurer refused it</button></li></ul></section>
  <ModalDialog v-if="refusing" :title="`${refusing.number} was refused`" @close="refusing = null"><form class="space-y-4 text-sm" novalidate @submit.prevent="refuse"><TextField v-model="why" label="What did the insurer say?" required maxlength="500" :error="form.fields.value.why" /><label class="flex items-center gap-2"><input v-model="patientPays" type="checkbox">The patient pays {{ formatMoney(refusing.amount) }} instead</label>
    <p v-if="record.values.state === 'SENT'" class="text-quiet">A credit note is started, because the invoice went out already.</p><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Save</UButton></div></form></ModalDialog>
</template>

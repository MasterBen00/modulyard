<script setup lang="ts">
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatDate, formatMoney, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { SALARY, useRefresh } from './payroll'

interface Entry { date: string; runId: string | null; runName: string | null; amount: string; balance: string }
const props = defineProps<{ type: RecordType; record: Rec }>()
const refresh = useRefresh()
const base = `/api/payroll/loans/${props.record.id}`
const state = computed(() => props.record.values.state as string)
const may = can('payroll.loan.pay') && can(SALARY)
const entries = ref<Entry[]>()
async function load() { await attempt(async () => { entries.value = await post<Entry[]>(`${base}/entries`) }) }
const dialog = ref<'out' | 'back' | null>(null)
const form = useForm()
const values = ref({ on: today(), bankId: null as string | null, before: false, amount: '' })
function open(kind: 'out' | 'back') {
  values.value = { on: today(), bankId: null, before: false, amount: kind === 'back' ? String(props.record.values.balance ?? '') : '' }
  form.problem.value = ''
  form.fields.value = {}
  dialog.value = kind
}
async function send() {
  const { on, bankId, before, amount } = values.value
  if (!(await form.submit(() => (dialog.value === 'out' ? post(`${base}/pay-out`, { on, bankId, before }) : post(`${base}/pay-back`, { on, bankId, amount: amount.replaceAll(',', '') || null }))))) return
  toast('Saved')
  dialog.value = null
  if (entries.value) await load()
  await refresh()
}
</script>

<template>
  <section class="panel p-5 text-sm" aria-label="Paying back">
    <h2 class="font-semibold">Paying out and back</h2>
    <p v-if="state === 'DRAFT'" class="mt-2 text-quiet">Pay runs take instalments once the money is paid out.</p>
    <div class="mt-3 flex flex-wrap gap-2">
      <UButton v-if="may && state === 'DRAFT' && !record.archived" size="sm" icon="i-lucide-hand-coins" @click="open('out')">Pay out</UButton>
      <UButton v-if="may && state === 'OPEN'" size="sm" color="neutral" variant="outline" icon="i-lucide-undo-2" @click="open('back')">Money comes back</UButton>
      <UButton v-if="can(SALARY) && state !== 'DRAFT' && !entries" size="sm" color="neutral" variant="outline" @click="load">Show what was paid back</UButton>
    </div>
    <p v-if="entries && !entries.length" class="mt-3 text-quiet">Nothing was paid back yet.</p>
    <ul v-else-if="entries" class="mt-3 divide-y divide-line">
      <li v-for="(e, i) in entries" :key="i" class="py-2 last:pb-0"><span class="flex justify-between gap-3"><RouterLink v-if="e.runId" :to="`/r/payroll.run/${e.runId}`" class="link min-w-0 break-words">{{ e.runName }}</RouterLink><span v-else>Paid back</span><span class="shrink-0 font-medium tabular-nums">{{ formatMoney(e.amount) }}</span></span><span class="block text-quiet tabular-nums">{{ formatDate(e.date) }}, {{ formatMoney(e.balance) }} still owed</span></li>
    </ul>
  </section>
  <ModalDialog v-if="dialog" :title="dialog === 'out' ? 'Pay out' : 'Money comes back'" @close="dialog = null">
    <form class="space-y-4" novalidate @submit.prevent="send">
      <TextField v-if="dialog === 'back'" v-model="values.amount" label="Amount" inputmode="decimal" :error="form.fields.value.amount" />
      <TextField v-model="values.on" label="Date" type="date" :error="form.fields.value.on" />
      <label v-if="dialog === 'out'" class="flex items-start gap-2.5 text-sm font-medium"><input v-model="values.before" type="checkbox" class="mt-0.5" />It was paid out before, and the books have it already</label>
      <FormField v-if="!values.before" v-slot="x" :label="dialog === 'out' ? 'Paid from' : 'Received on'" :error="form.fields.value.bankId"><LinkInput :id="x.id" v-model="values.bankId" link-to="accounting.account" where="kind=BANK" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Save</UButton>
    </form>
  </ModalDialog>
</template>

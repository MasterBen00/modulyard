<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, formatNumber, today } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { API, addDays, decimal } from './kit'

interface Delivery { id: string; number: string; onDate: string; dirty: string; clean: string; shrinkage: string; total: string }
interface Linen { stock: string; unit: string; nextVisit: string | null; deliveries: Delivery[]; bills: { month: string; invoiceId: string }[] }
const props = defineProps<{ record: Rec; type: RecordType }>()
const client = useQueryClient()
const path = computed(() => API + '/linen/' + props.record.id)
const { data, error } = useQuery({ queryKey: computed(() => ['side', 'linen', props.record.id]), queryFn: () => get<Linen>(path.value) })
const count = useForm()
const bill = useForm()
const v = reactive({ onDate: today(), dirty: '0', clean: '0', shrinkage: '0', note: '' })
const month = ref(addDays(today().slice(0, 7) + '-01', -1).slice(0, 7))
const qtyLabel = { dirty: 'Dirty in', clean: 'Clean out', shrinkage: 'Lost' }
const refresh = () => Promise.all(['side', 'list', 'record'].map((key) => client.invalidateQueries({ queryKey: [key] })))

async function save() {
  if (!(await count.submit(() => post(API + '/linen', { ...v, contractId: props.record.id, dirty: decimal(v.dirty), clean: decimal(v.clean), shrinkage: decimal(v.shrinkage) })))) return
  Object.assign(v, { dirty: '0', clean: '0', shrinkage: '0', note: '' })
  await refresh()
  toast('Delivery saved')
}
async function invoice() {
  if (!(await bill.submit(() => post(path.value + '/bill', { month: month.value ? month.value + '-01' : null })))) return
  await refresh()
  toast('Monthly bill posted')
}
</script>

<template>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <section v-if="data" class="panel space-y-4 p-4 text-sm">
    <h2 class="font-semibold">Linen at the customer</h2>
    <p>{{ formatNumber(data.stock) }} {{ data.unit === 'KG' ? 'kg' : Number(data.stock) === 1 ? 'piece' : 'pieces' }}<template v-if="data.nextVisit"> · Next visit {{ formatDate(data.nextVisit) }}</template></p>
    <details v-if="can('laundry.counter.work')" class="rounded-md border border-line p-3"><summary class="cursor-pointer font-medium">Count a delivery</summary>
      <form class="mt-3 space-y-3" novalidate @submit.prevent="save">
        <TextField v-model="v.onDate" label="Delivery date" type="date" :error="count.fields.value.onDate" />
        <div class="grid gap-2 sm:grid-cols-3"><TextField v-for="(label, key) in qtyLabel" :key="key" v-model="v[key]" :label inputmode="decimal" :error="count.fields.value[key]" /></div>
        <TextField v-model="v.note" label="Delivery note" :error="count.fields.value.note" />
        <p v-if="count.problem.value && !Object.keys(count.fields.value).length" role="alert" class="text-bad">{{ count.problem.value }}</p>
        <UButton type="submit" :loading="count.busy.value">Save delivery</UButton>
      </form>
    </details>
    <ul class="divide-y divide-line">
      <li v-for="d in data.deliveries" :key="d.id" class="space-y-1 py-2">
        <div class="flex flex-wrap justify-between gap-2"><RouterLink class="link" :to="`/r/laundry.linen/${d.id}`">{{ d.number }}</RouterLink><span>{{ formatDate(d.onDate) }}</span></div>
        <p class="text-quiet">Dirty {{ formatNumber(d.dirty) }} · Clean {{ formatNumber(d.clean) }} · Lost {{ formatNumber(d.shrinkage) }} · {{ formatMoney(d.total) }}</p>
      </li>
    </ul>
    <form v-if="can('laundry.money.record')" class="space-y-3 border-t border-line pt-3" novalidate @submit.prevent="invoice">
      <TextField v-model="month" label="Month to bill" type="month" :error="bill.fields.value.month" />
      <p v-if="bill.problem.value && !bill.fields.value.month" role="alert" class="text-bad">{{ bill.problem.value }}</p>
      <UButton type="submit" :loading="bill.busy.value">Post monthly bill</UButton>
    </form>
    <ul v-if="data.bills.length" class="space-y-1"><li v-for="b in data.bills" :key="b.invoiceId"><RouterLink :to="`/r/accounting.invoice/${b.invoiceId}`" class="link">Bill for {{ b.month.slice(0, 7) }}</RouterLink></li></ul>
  </section>
</template>

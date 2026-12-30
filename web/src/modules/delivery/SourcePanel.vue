<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, today } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { typed, useRefresh } from './stops'

/** Beside a stock delivery, transfer, order or return: the delivery job for it, or a button to make one. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const router = useRouter()
const refresh = useRefresh()
const form = useForm()
const path = computed(() => `/api/delivery/sources/${props.type.key}/${props.record.id}`)
const { data } = useQuery({ queryKey: computed(() => ['delivery', 'source', props.record.id, props.record.version]), queryFn: () => get<{ id: string; number: string; state: string; date: string; driver: string | null; shipment: string | null; proof: string[] }[]>(path.value), enabled: () => can('delivery.job.view') })
const states: Record<string, string> = { NEW: 'To plan', PLANNED: 'Planned', OUT: 'On the way', DONE: 'Done', FAILED: 'Did not work', RETURNED: 'Returned', CANCELLED: 'Cancelled' }
const proofLabels: Record<string, string> = { PHOTO: 'Photo', SIGNATURE: 'Signature', CODE: 'Customer code', BARCODE: 'Parcel scan' }
const live = computed(() => data.value?.some((j) => !j.shipment && !['CANCELLED', 'RETURNED'].includes(j.state)))
const state = computed(() => String(props.record.values.state))
const collects = computed(() => props.type.key === 'sales.return')
const may = computed(() => can('delivery.job.create') && !props.record.archived && !live.value && !['CANCELLED', 'DRAFT', 'HELD'].includes(state.value) && props.record.values.kind !== 'SUPPLIER_RETURN')
const total = computed(() => (props.type.key === 'sales.order' ? String(props.record.values.total ?? '') : ''))
const open = ref(false)
const v = ref({ date: '', parcels: '1', weight: '', cashDue: '' })
function start() {
  const promised = String(props.record.values.promisedOn ?? props.record.values.expectedOn ?? '')
  v.value = { date: promised > today() ? promised : today(), parcels: '1', weight: '', cashDue: '' }
  open.value = true
}
async function make() {
  let id = ''
  if (!(await form.submit(async () => { id = (await post<{ id: string }>(path.value, { date: v.value.date || null, parcels: Number(v.value.parcels) || null, weight: typed(v.value.weight), cashDue: typed(v.value.cashDue) })).id }))) return
  await refresh()
  await router.push(`/r/delivery.job/${id}`)
}
</script>

<template>
  <section v-if="data && (data.length || may)" class="panel p-4 text-sm" aria-label="Delivery job">
    <h2 class="font-semibold">{{ collects ? 'Collecting it' : 'Bringing it' }}</h2>
    <ul v-if="data.length" class="mt-2 divide-y divide-line">
      <li v-for="j in data" :key="j.id" class="flex justify-between gap-3 py-2">
        <span class="min-w-0">
          <RouterLink class="link" :to="`/r/delivery.job/${j.id}`">{{ j.number }}</RouterLink>
          <span class="block text-quiet">{{ formatDate(j.date) }}{{ j.driver ? `, ${j.driver}` : '' }}<template v-if="j.shipment"> · {{ j.shipment === 'Draft' ? 'Stock shipment' : j.shipment }}</template></span>
          <RouterLink v-if="j.proof.length" class="link" :to="`/r/delivery.job/${j.id}#delivery-proof`">Proof: {{ j.proof.map((kind) => proofLabels[kind] ?? kind).join(', ') }}</RouterLink>
        </span>
        <span class="shrink-0 text-quiet">{{ states[j.state] }}</span>
      </li>
    </ul>
    <p v-else class="mt-1 text-quiet">{{ collects ? 'A driver can collect it from the customer.' : 'No driver has it yet.' }}</p>
    <UButton v-if="may" class="mt-3" color="neutral" variant="outline" icon="i-lucide-truck" @click="start">{{ collects ? 'Let a driver collect it' : 'Make a delivery job' }}</UButton>
    <ModalDialog v-if="open" :title="collects ? 'Collect this return' : 'Make a delivery job'" @close="open = false">
      <form class="space-y-4" novalidate @submit.prevent="make">
        <FormField v-slot="x" label="Day" :error="form.fields.value.date"><input :id="x.id" v-model="v.date" type="date" class="input" /></FormField>
        <div class="grid grid-cols-2 gap-3"><TextField v-model="v.parcels" label="Parcels" inputmode="numeric" :error="form.fields.value.parcels" /><TextField v-model="v.weight" label="Weight, kg" inputmode="decimal" :error="form.fields.value.weight" /></div>
        <div v-if="!collects && type.key !== 'inventory.transfer'"><TextField v-model="v.cashDue" label="Cash to collect at the door" inputmode="decimal" help="Empty: what an online order still has to pay at the door, otherwise nothing." :error="form.fields.value.cashDue" /><UButton v-if="Number(total)" size="xs" color="neutral" variant="ghost" class="mt-1" @click="v.cashDue = total">Use the whole order</UButton></div>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Make the job</UButton>
      </form>
    </ModalDialog>
  </section>
</template>

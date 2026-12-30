<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { useRefresh } from './payroll'

interface Returned {
  id: string; slip: string; name: string; amount: string; rejectedOn: string; rejectionReference: string; reason: string
  returnEntry: string; retryOn: string | null; retryReference: string | null; retryEntry: string | null
}
const props = defineProps<{ run: string; people: { slipId: string; name: string }[]; paidOn: string | null }>()
const path = computed(() => `/api/payroll/runs/${props.run}/transfers`)
const { data, error } = useQuery({ queryKey: computed(() => ['payroll', 'returned-transfers', props.run]), queryFn: () => get<Returned[]>(path.value), retry: false })
const available = computed(() => props.people.filter((p) => !data.value?.some((r) => r.slip === p.slipId && !r.retryOn)))
const open = ref(false)
const retry = ref<Returned | null>(null)
const values = ref({ slip: '', on: today(), reference: '', reason: '', bankId: null as string | null })
const form = useForm()
const refresh = useRefresh()

function start(row: Returned | null) {
  retry.value = row
  values.value = { slip: '', on: today(), reference: '', reason: '', bankId: null }
  form.fields.value = {}
  form.problem.value = ''
  open.value = true
}

async function save() {
  const { slip, on, reference, reason, bankId } = values.value
  const row = retry.value
  const worked = await form.submit(() => row
    ? post(`${path.value}/${row.id}/retry`, { on, reference, bankId })
    : post(path.value, { slip: slip || null, on, reference, reason }))
  if (worked) {
    open.value = false
    toast(row ? 'Retry payment recorded' : 'Returned transfer recorded')
    await refresh()
  }
}
</script>

<template>
  <section class="panel p-5 text-sm" aria-label="Returned payroll transfers">
    <header class="flex flex-wrap items-center justify-between gap-3">
      <h2 class="font-semibold">Returned transfers</h2>
      <UButton v-if="available.length" size="sm" color="neutral" variant="outline" @click="start(null)">Record returned transfer</UButton>
    </header>
    <p v-if="error" role="alert" class="mt-2 text-bad">{{ error.message }}</p>
    <p v-else-if="data && !data.length" class="mt-2 text-quiet">No transfers have been returned for this run.</p>
    <ul v-else-if="data?.length" class="mt-3 divide-y divide-line">
      <li v-for="row in data" :key="row.id" class="space-y-1.5 py-3">
        <p class="flex justify-between gap-4 font-medium"><span>{{ row.name }}</span><span class="tabular-nums">{{ formatMoney(row.amount) }}</span></p>
        <p class="text-quiet">{{ formatDate(row.rejectedOn) }} · {{ row.rejectionReference }} · {{ row.reason }}</p>
        <p v-if="row.retryOn">Paid again {{ formatDate(row.retryOn) }} · {{ row.retryReference }}</p>
        <div class="flex flex-wrap items-center gap-3">
          <RouterLink v-if="can('accounting.entry.view')" class="link" :to="`/r/accounting.entry/${row.returnEntry}`">Return journal entry</RouterLink>
          <RouterLink v-if="row.retryEntry && can('accounting.entry.view')" class="link" :to="`/r/accounting.entry/${row.retryEntry}`">Retry journal entry</RouterLink>
          <UButton v-if="!row.retryOn" size="sm" variant="outline" @click="start(row)">Record retry payment</UButton>
        </div>
      </li>
    </ul>
    <ModalDialog v-if="open" :title="retry ? 'Record retry payment' : 'Record a returned transfer'" @close="open = false">
      <form class="space-y-4 text-sm" @submit.prevent="save">
        <p v-if="retry">{{ retry.name }} · {{ formatMoney(retry.amount) }}</p>
        <FormField v-else v-slot="x" label="Payslip" :error="form.fields.value.slip">
          <select :id="x.id" v-model="values.slip" class="input" required>
            <option value="" disabled>Choose an employee</option>
            <option v-for="p in available" :key="p.slipId" :value="p.slipId">{{ p.name }}</option>
          </select>
        </FormField>
        <TextField v-model="values.on" :label="retry ? 'Paid on' : 'Returned on'" type="date" :min="retry?.rejectedOn ?? paidOn ?? undefined" :max="today()" :error="form.fields.value.on" required />
        <TextField v-model="values.reference" label="Bank reference" :error="form.fields.value.reference" required />
        <FormField v-if="retry" v-slot="x" label="Paid from" :error="form.fields.value.bankId">
          <LinkInput :id="x.id" v-model="values.bankId" link-to="accounting.account" where="kind=BANK" :invalid="x.invalid" :describedby="x.describedby" />
        </FormField>
        <TextField v-else v-model="values.reason" label="Bank reason" :error="form.fields.value.reason" required />
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Save</UButton>
      </form>
    </ModalDialog>
  </section>
</template>

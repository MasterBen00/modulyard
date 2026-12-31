<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoney } from '../../core/format'
import type { One } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

interface Deposit { parcels: { job: string; number: string; amount: string; own: boolean; byHand: boolean; receipt: string | null }[]; remaining: string; entry: string | null; reconciled: boolean; booked: boolean }
const props = defineProps<{ type: { key: string }; record: One['record'] }>()
const client = useQueryClient()
const paths: Record<string, string> = { 'delivery.handover': 'handovers', 'delivery.claim': 'claims', 'delivery.payout': 'payouts' }
const states: Record<string, string> = { handovers: 'DONE', claims: 'ACCEPTED', payouts: 'DRAFT' }
const labels: Record<string, string> = { handovers: 'Post to Accounting', claims: 'Post claim payment', payouts: 'Post merchant payout' }
const kind = computed(() => paths[props.type.key] ?? '')
const handover = computed(() => kind.value === 'handovers')
const mayPost = computed(() => can('delivery.accounts.post') && !props.record.archived)
const open = computed(() => states[kind.value] === props.record.values.state && !props.record.values.entryId && !props.record.values.bookedOn)
const label = computed(() => labels[kind.value])
const theirs = computed(() => !!deposit.value?.parcels.some((p) => !p.own))
const bankNeeded = computed(() => (handover.value ? !!deposit.value?.parcels.some((p) => !p.byHand) : kind.value !== 'payouts' || Number(props.record.values.net) > 0))
const places = computed(() => (handover.value && !theirs.value ? banks.value : banks.value?.filter((b) => !b.cash)) ?? [])
const dialog = ref(false)
const bank = ref('')
const form = useForm()
const { data: banks, error: bankError } = useQuery({
  queryKey: ['delivery', 'account-banks'], queryFn: () => get<{ id: string; name: string; cash: boolean }[]>('/api/delivery/accounts/banks'),
  enabled: computed(() => dialog.value && bankNeeded.value),
})
const { data: deposit } = useQuery({
  queryKey: computed(() => ['delivery', 'deposits', props.record.id, props.record.version]), queryFn: () => get<Deposit>(`/api/delivery/handovers/${props.record.id}/deposit`),
  enabled: computed(() => mayPost.value && handover.value),
})
const { data: eligible } = useQuery({
  queryKey: computed(() => ['delivery', 'posting', kind.value, props.record.id]), queryFn: () => get<boolean>(`/api/delivery/accounts/${kind.value}/${props.record.id}/eligible`),
  enabled: computed(() => mayPost.value && open.value && !handover.value),
})

async function save() {
  const path = `/api/delivery/${kind.value}/${props.record.id}/${handover.value ? 'deposit' : 'post'}`
  const allocations = handover.value ? Object.fromEntries((deposit.value?.parcels ?? []).map((parcel) => [parcel.job, parcel.amount])) : undefined
  if (!(await form.submit(() => post(path, { bankId: bank.value || null, version: props.record.version, allocations })))) return
  dialog.value = false
  toast('Posted to Accounting')
  await client.invalidateQueries()
}
</script>

<template>
  <section v-if="record.values.entryId || (record.values.bookedOn && deposit) || (mayPost && open && (eligible || deposit))" class="panel space-y-3 p-4 text-sm" aria-label="Courier accounting">
    <h2 class="font-semibold">Courier accounting</h2>
    <p v-if="record.values.entryId">
      <RouterLink v-if="can('accounting.entry.view')" class="link" :to="`/r/accounting.entry/${record.values.entryId}`">Accounting entry</RouterLink>
      <span v-else>Posted to Accounting</span>
      <span v-if="deposit"> · {{ deposit.reconciled ? 'Matched to bank statement' : 'Awaiting bank reconciliation' }}</span>
    </p>
    <ul v-if="deposit?.booked && deposit.parcels.some((p) => p.own)" class="divide-y divide-line" aria-label="Payments of customers">
      <li v-for="p in deposit.parcels.filter((x) => x.own)" :key="p.job" class="flex justify-between gap-3 py-2"><span>{{ p.number }}: <RouterLink v-if="p.receipt && can('accounting.receipt.view')" class="link" :to="`/r/accounting.receipt/${p.receipt}`">payment booked</RouterLink><template v-else>{{ p.receipt ? 'payment booked' : 'was paid already' }}</template></span><span class="tabular-nums">{{ formatMoney(p.amount) }}</span></li>
    </ul>
    <template v-if="!record.values.entryId && !record.values.bookedOn">
      <p v-if="deposit && Number(deposit.remaining)" class="text-quiet">{{ formatMoney(deposit.remaining) }} of this handover belongs to jobs that cannot be booked here: they have no customer, their merchant is settled outside Accounting, or their payment was written down by hand.</p>
      <UButton v-else color="neutral" variant="outline" @click="dialog = true">{{ label }}</UButton>
    </template>
  </section>
  <ModalDialog v-if="dialog" :title="label ?? 'Post to Accounting'" @close="dialog = false">
    <form class="space-y-4 text-sm" @submit.prevent="save">
      <ul v-if="deposit?.parcels.length" class="divide-y divide-line" aria-label="Parcels in this deposit">
        <li v-for="parcel in deposit.parcels" :key="parcel.job" class="flex justify-between gap-3 py-2"><span>{{ parcel.number }}<span v-if="parcel.own" class="block text-quiet">{{ parcel.byHand ? 'Paid already, nothing is booked again' : 'Pays the invoice of the customer' }}</span></span><span>{{ formatMoney(parcel.amount) }}</span></li>
      </ul>
      <FormField v-if="bankNeeded" v-slot="x" :label="handover && !theirs ? 'Where the money is now' : 'Bank account'" :error="form.fields.value.bankId">
        <select :id="x.id" v-model="bank" class="input w-full" required><option value="">Choose an account</option><option v-for="b in places" :key="b.id" :value="b.id">{{ b.name }}</option></select>
      </FormField>
      <p v-if="kind === 'payouts' && Number(record.values.net) < 0">This posts an amount owed by the merchant.</p>
      <p v-if="bankError || form.problem.value" class="text-bad" role="alert">{{ bankError?.message || form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value" :disabled="bankNeeded && !bank">Post to Accounting</UButton>
    </form>
  </ModalDialog>
</template>

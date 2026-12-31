<script setup lang="ts">
import { computed, ref } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import { can, company } from '../../core/session'
import { newWith, type One } from '../../core/records/types'

const props = defineProps<{ record: One['record'] }>()
const day = ref(new Intl.DateTimeFormat('en-CA', { timeZone: company.value?.timeZone }).format(new Date()))
const labels = computed(() => ({ merchantId: String(props.record.values.name) }))
interface StatementLine { kind: 'DEPOSIT' | 'PAYOUT' | 'CLAIM'; id: string; number: string; date: string; charges: string; net: string; entry: string | null; reconciled: boolean }
const types = { DEPOSIT: 'handover', PAYOUT: 'payout', CLAIM: 'claim' }
const names = { DEPOSIT: 'Bank deposit', PAYOUT: 'Payout', CLAIM: 'Claim payment' }
const seeStatement = computed(() => can('accounting.entry.view'))
const { data: statement, error: statementError } = useQuery({
  queryKey: computed(() => ['delivery', 'merchant-statement', props.record.id]),
  queryFn: () => get<StatementLine[]>(`/api/delivery/merchants/${props.record.id}/statement`),
  enabled: seeStatement,
})
</script>

<template>
  <section class="panel space-y-4 p-5 text-sm">
    <h2 class="font-semibold">Parcels</h2>
    <p class="text-quiet">Give this contact access to the customer portal, and they add parcels there themselves, one by one or from a spreadsheet.</p>
    <div class="flex flex-wrap items-end gap-2">
      <div><label for="label-day" class="mb-1 block font-medium">Sent in on</label><input id="label-day" v-model="day" type="date" class="input w-auto" /></div>
      <UButton color="neutral" variant="outline" icon="i-lucide-printer" :to="`/delivery/labels?merchant=${record.id}&day=${day}`">Labels</UButton>
    </div>
    <div class="flex flex-wrap gap-2">
      <UButton v-if="can('delivery.job.create')" color="neutral" variant="outline" icon="i-lucide-plus" :to="newWith('delivery.job', { merchantId: record.id }, labels)">Add a parcel</UButton>
      <UButton v-if="can('delivery.payout.create')" color="neutral" variant="outline" icon="i-lucide-hand-coins" :to="newWith('delivery.payout', { merchantId: record.id }, labels)">Start a payout</UButton>
    </div>
  </section>
  <section v-if="seeStatement" class="panel p-5 text-sm" aria-label="Merchant statement">
    <h2 class="font-semibold">Merchant statement</h2>
    <p v-if="statementError" class="mt-2 text-bad" role="alert">{{ statementError.message }}</p>
    <p v-else-if="statement && !statement.length" class="mt-2 text-quiet">No deposits, payouts or claim payments yet.</p>
    <ul v-else class="divide-y divide-line">
      <li v-for="line in statement" :key="line.id" class="flex flex-wrap items-start justify-between gap-2 py-3">
        <div>
          <RouterLink class="link font-medium" :to="`/r/delivery.${types[line.kind]}/${line.id}`">{{ names[line.kind] }} · {{ line.number }}</RouterLink>
          <p class="text-quiet">{{ formatDate(line.date) }}<template v-if="line.reconciled"> · Matched to bank statement</template></p>
          <RouterLink v-if="line.entry" class="link" :to="`/r/accounting.entry/${line.entry}`">Accounting entry</RouterLink>
        </div>
        <div class="text-right">{{ formatMoney(line.net) }}<p v-if="Number(line.charges)" class="text-quiet">Fees {{ formatMoney(line.charges) }}</p></div>
      </li>
    </ul>
  </section>
</template>

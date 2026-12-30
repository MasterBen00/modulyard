<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import { can } from '../../core/session'

interface Allocation { settlementId: string; type: string; id: string; number: string; amount: string; date: string }
interface Document {
  id: string; number: string; kind: string; date: string; amount: string; balance: string; allocations: Allocation[]
}
interface CurrencyGroup { currency: string; documents: Document[] }

const props = defineProps<{ id: string }>()
const { data, isError } = useQuery({
  queryKey: computed(() => ['side', 'sales.order', props.id, 'billing']),
  queryFn: () => get<CurrencyGroup[]>(`/api/sales/orders/${props.id}/billing`),
  enabled: () => can('accounting.invoice.view'),
})
const titles: Record<string, string> = { NORMAL: 'Invoice', CREDIT: 'Credit note', DEBIT: 'Debit note' }
</script>

<template>
  <section v-if="data?.length || isError" class="panel space-y-3 p-4 text-sm" aria-label="Order billing">
    <h2 class="font-semibold">Order billing</h2>
    <p v-if="isError" role="status" class="text-quiet">Billing could not load.</p>
    <div v-for="group in data" :key="group.currency">
      <h3 class="text-quiet">{{ group.currency }}</h3>
      <ul class="divide-y divide-line">
        <li v-for="doc in group.documents" :key="doc.id" class="space-y-1 py-2">
          <div class="flex flex-wrap items-baseline justify-between gap-x-3">
            <RouterLink :to="`/r/accounting.invoice/${doc.id}`" class="link break-words">{{ titles[doc.kind] }} {{ doc.number }}</RouterLink>
            <span class="text-quiet">{{ formatDate(doc.date) }}</span>
          </div>
          <dl class="flex flex-wrap gap-x-4 gap-y-1 tabular-nums">
            <div><dt class="text-quiet">Amount</dt><dd>{{ formatMoney(doc.amount, group.currency) }}</dd></div>
            <div><dt class="text-quiet">{{ doc.kind === 'CREDIT' ? 'Unused' : 'Still open' }}</dt><dd>{{ formatMoney(doc.balance, group.currency) }}</dd></div>
          </dl>
          <ul v-if="doc.allocations.length" class="space-y-1 border-l-2 border-line pl-3">
            <li v-for="allocation in doc.allocations" :key="allocation.settlementId" class="flex flex-wrap justify-between gap-x-3">
              <RouterLink :to="`/r/${allocation.type}/${allocation.id}`" class="link break-words">{{ allocation.number }}</RouterLink>
              <span class="tabular-nums">{{ formatMoney(allocation.amount, group.currency) }} <span class="text-quiet">applied {{ formatDate(allocation.date) }}</span></span>
            </li>
          </ul>
        </li>
      </ul>
    </div>
  </section>
</template>

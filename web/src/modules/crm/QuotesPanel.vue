<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoney } from '../../core/format'
import { attempt } from '../../core/ui/toast'

/** Quotes made from this deal. When the customer accepts one, the deal takes its value and is won. */
const props = defineProps<{ id: string }>()
interface Quote { id: string; number: string; title: string | null; state: string; total: number | null; order: string | null; orderNumber: string | null }
const path = `/api/m/crm/deals/${props.id}/quotes`
const router = useRouter()
const { data } = useQuery({ queryKey: ['crm', 'quotes', props.id], queryFn: () => get<{ here: boolean; mayMake: boolean; quotes: Quote[] }>(path) })
const states: Record<string, string> = { DRAFT: 'Draft', WAITING: 'Waiting for approval', READY: 'Waiting for an answer', ACCEPTED: 'Accepted', DECLINED: 'Declined', EXPIRED: 'Ended', CANCELLED: 'Cancelled' }
const make = () => attempt(async () => { const { id } = await post<{ id: string }>(path); await router.push(`/r/sales.quote/${id}`) })
</script>

<template>
  <section v-if="data?.here && (data.mayMake || data.quotes.length)" class="panel p-4 text-sm" aria-label="Quotes">
    <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Quotes</h2><UButton v-if="data.mayMake" size="sm" color="neutral" variant="outline" icon="i-lucide-file-plus-2" @click="make">Make a quote</UButton></div>
    <p v-if="!data.quotes.length" class="mt-2 text-quiet">None yet. A quote starts with the customer and the value of this deal.</p>
    <ul v-else class="mt-2 divide-y divide-line">
      <li v-for="q in data.quotes" :key="q.id" class="py-2 last:pb-0">
        <span class="flex justify-between gap-3"><RouterLink class="link min-w-0 truncate" :to="`/r/sales.quote/${q.id}`">{{ q.number }}</RouterLink><span class="shrink-0 tabular-nums">{{ formatMoney(q.total) }}</span></span>
        <span class="block text-quiet">{{ states[q.state] }}<template v-if="q.order">, order <RouterLink class="link" :to="`/r/sales.order/${q.order}`">{{ q.orderNumber }}</RouterLink></template></span>
      </li>
    </ul>
  </section>
</template>

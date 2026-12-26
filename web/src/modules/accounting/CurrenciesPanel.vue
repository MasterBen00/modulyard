<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, formatNumber } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import { attempt } from '../../core/ui/toast'

/** What money in other currencies is worth on the last day of a month, and booking the difference. */
const props = defineProps<{ month: string }>()
interface Standing { currency: string; what: string; foreign: string; booked: string; rate: string | null; rateOf: string | null; value: string | null; difference: string | null }
const lastDay = (month: string) => new Date(Date.UTC(Number(month.slice(0, 4)), Number(month.slice(5, 7)), 0)).toISOString().slice(0, 10)
const on = ref(lastDay(props.month))
watch(() => props.month, (month) => { on.value = lastDay(month) })
const client = useQueryClient()
const { data } = useQuery({ queryKey: ['list', 'currencies', on], queryFn: () => get<Standing[]>(`/api/accounting/currencies?on=${on.value}`), enabled: () => !!on.value })
const busy = ref(false)
async function book() {
  busy.value = true
  if (await attempt(() => post('/api/accounting/currencies', { date: on.value }), 'Booked')) await client.invalidateQueries({ queryKey: ['list'] })
  busy.value = false
}
</script>

<template>
  <section v-if="data?.length" class="panel mt-6 max-w-4xl p-5" aria-label="Other currencies">
    <div class="mb-4 flex flex-wrap items-end gap-3">
      <div class="mr-auto min-w-0"><h2 class="font-semibold">Other currencies</h2><p class="mt-1 text-sm text-quiet">What they are worth on this day. Doing it again only books what changed.</p></div>
      <FormField v-slot="x" label="On"><input :id="x.id" v-model="on" type="date" class="input" /></FormField>
      <UButton :disabled="busy || data.some((s) => !s.rate)" @click="book">Book the difference</UButton>
    </div>
    <div class="overflow-x-auto"><table class="table">
      <thead><tr><th>What</th><th class="text-right">Amount</th><th class="text-right">In the books</th><th class="text-right">Rate</th><th class="text-right">Worth</th><th class="text-right">Difference</th></tr></thead>
      <tbody><tr v-for="s in data" :key="s.currency + s.what">
        <td>{{ s.what }}</td><td class="text-right whitespace-nowrap tabular-nums">{{ formatMoney(s.foreign, s.currency) }}</td><td class="text-right tabular-nums">{{ formatMoney(s.booked) }}</td>
        <td class="text-right whitespace-nowrap tabular-nums"><template v-if="s.rate">{{ formatNumber(s.rate) }}<span class="block text-xs text-quiet">{{ formatDate(s.rateOf) }}</span></template><RouterLink v-else class="link" to="/r/accounting.exchange_rate/new">Add a rate</RouterLink></td>
        <td class="text-right tabular-nums">{{ formatMoney(s.value) }}</td><td class="text-right tabular-nums">{{ formatMoney(s.difference) }}</td>
      </tr></tbody>
    </table></div>
  </section>
</template>

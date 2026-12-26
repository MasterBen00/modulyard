<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatNumber, today } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'

interface Row { item: string; name: string; unit: string; warehouse: string; warehouseName: string; onHand: string; incoming: string; outgoing: string; atLeast: string; quantity: string; neededOn: string | null; waiting: string[] }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['list', 'to-make'], queryFn: () => get<Row[]>('/api/manufacturing/to-make') })
const key = (r: Row) => `${r.item} ${r.warehouse}`
const picked = reactive<Record<string, { on: boolean; quantity: string; due: string }>>({})
watch(data, (rows) => { for (const r of rows ?? []) picked[key(r)] = { on: true, quantity: String(Number(r.quantity)), due: r.neededOn ?? today() } }, { immediate: true })
const chosen = computed(() => (data.value ?? []).filter((r) => picked[key(r)]?.on))
const busy = ref(false)
async function plan() {
  busy.value = true
  await attempt(() => post('/api/manufacturing/to-make', { rows: chosen.value.map((r) => ({ item: r.item, warehouse: r.warehouse, quantity: picked[key(r)]!.quantity, dueOn: picked[key(r)]!.due, orderNumber: r.waiting.join(', ') || null })) }), chosen.value.length === 1 ? 'One order planned' : `${chosen.value.length} orders planned`)
  await client.invalidateQueries({ queryKey: ['list'] })
  busy.value = false
}
</script>

<template>
  <PageHeader title="What to make" note="Products that run short because of orders, or fall below their lowest amount.">
    <UButton color="neutral" variant="outline" to="/r/manufacturing.order">Production orders</UButton>
    <UButton v-if="data?.length" icon="i-lucide-hammer" :disabled="!chosen.length" :loading="busy" @click="plan">Plan {{ chosen.length === 1 ? 'one order' : `${chosen.length} orders` }}</UButton>
  </PageHeader>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-64 rounded-xl" aria-label="Loading" />
  <UEmpty v-else-if="!data.length" icon="i-lucide-circle-check" title="Nothing to make" description="There is enough of everything that has a material list. Set the lowest amount of a product under Reorder rules." />
  <ul v-else class="panel divide-y divide-line text-sm">
    <li v-for="r in data" :key="key(r)" class="flex flex-wrap items-start gap-x-4 gap-y-3 px-4 py-3">
      <input v-model="picked[key(r)]!.on" type="checkbox" class="mt-1" :aria-label="`Make ${r.name}`" />
      <div class="min-w-0 flex-1 basis-60">
        <RouterLink :to="`/r/catalogue.item/${r.item}`" class="link break-words">{{ r.name }}</RouterLink><span class="text-quiet"> in {{ r.warehouseName }}</span>
        <p class="text-quiet">{{ formatNumber(r.onHand) }} in stock, {{ formatNumber(r.incoming) }} coming, {{ formatNumber(r.outgoing) }} asked for<template v-if="Number(r.atLeast)">, at least {{ formatNumber(r.atLeast) }} should stay</template></p>
        <p v-if="r.waiting.length" class="break-words text-quiet">For {{ r.waiting.join(', ') }}<template v-if="r.neededOn">, first needed on {{ formatDate(r.neededOn) }}</template></p>
      </div>
      <label class="flex items-center gap-2 text-quiet">Make<input v-model="picked[key(r)]!.quantity" class="input w-24 text-right tabular-nums" inputmode="decimal" :aria-label="`How many ${r.name}`" />{{ r.unit }}</label>
      <label class="flex items-center gap-2 text-quiet">by<input v-model="picked[key(r)]!.due" type="date" class="input w-38" :aria-label="`${r.name} due`" /></label>
    </li>
  </ul>
</template>

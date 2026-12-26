<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatMoney, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Level { onHand: string; reserved: string; available: string; incoming: string; outgoing: string }
interface Waiting { type: string; id: string; title: string | null; contact: string | null; date: string; quantity: string; promised: string | null }
interface ItemStock { unit: string; level: Level; warehouses: { id: string; name: string; level: Level }[]; outgoing: Waiting[]; incoming: Waiting[]; cost: string | null; value: string | null }
const counted = computed(() => props.record.values.kind === 'GOODS' && can('inventory.stock.view'))
const { data, error } = useQuery({ queryKey: computed(() => ['stock', props.record.id]), enabled: counted, queryFn: () => get<ItemStock>(`/api/inventory/items/${props.record.id}`) })
const places = computed(() => data.value?.warehouses.filter((w) => Object.values(w.level).some(Number)) ?? [])
const n = (value: string) => formatNumber(value)
</script>

<template>
  <section v-if="counted" class="panel p-4 text-sm" aria-label="Stock">
    <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-warehouse" class="size-4 text-quiet" />Stock</h2>
    <p v-if="error" class="mt-3 text-bad">{{ error.message }}</p>
    <template v-else-if="data">
      <p class="mt-3 text-2xl font-semibold tabular-nums" :class="Number(data.level.available) < 0 && 'text-bad'">{{ n(data.level.available) }} <span class="text-sm font-normal text-quiet">{{ data.unit }} available</span></p>
      <p class="mt-1 text-quiet">{{ n(data.level.onHand) }} on hand, {{ n(data.level.reserved) }} promised</p>
      <p v-if="data.value !== null && Number(data.value)" class="mt-1 text-quiet">Worth {{ formatMoney(data.value) }}<template v-if="data.cost">, {{ formatMoney(data.cost) }} each</template></p>
      <table v-if="places.length > 1" class="mt-3 w-full tabular-nums">
        <thead class="text-left text-quiet"><tr><th class="font-normal">Warehouse</th><th class="text-right font-normal">On hand</th><th class="text-right font-normal">Available</th></tr></thead>
        <tbody><tr v-for="w in places" :key="w.id"><td class="py-1">{{ w.name }}</td><td class="text-right">{{ n(w.level.onHand) }}</td><td class="text-right">{{ n(w.level.available) }}</td></tr></tbody>
      </table>
      <template v-for="list in [{ title: 'Going out', rows: data.outgoing }, { title: 'Coming in', rows: data.incoming }]" :key="list.title">
        <h3 v-if="list.rows.length" class="mt-4 font-medium">{{ list.title }}</h3>
        <ul v-if="list.rows.length" class="mt-1 max-h-56 space-y-1 overflow-y-auto">
          <li v-for="w in list.rows" :key="w.id" class="flex justify-between gap-3">
            <RouterLink :to="`/r/${w.type}/${w.id}`" class="link min-w-0 truncate">{{ w.contact ?? w.title ?? 'Transfer' }}, {{ formatDate(w.date) }}</RouterLink>
            <span class="shrink-0 text-right tabular-nums">{{ n(w.quantity) }}<span v-if="w.promised !== null" class="text-quiet"> ({{ n(w.promised) }} promised)</span></span>
          </li>
        </ul>
      </template>
      <div class="mt-4 flex flex-wrap gap-2">
        <UButton v-if="can('inventory.delivery.reserve') && data.outgoing.some((w) => w.type === 'inventory.delivery' && Number(w.promised) < Number(w.quantity))" color="neutral" variant="outline" icon="i-lucide-split" :to="`/inventory/share/${record.id}`">Share out</UButton>
        <UButton v-if="can('inventory.reports.view')" color="neutral" variant="outline" icon="i-lucide-history" :to="`/reports/inventory.stock_card?item=${record.id}`">Stock card</UButton>
        <UButton color="neutral" variant="outline" icon="i-lucide-barcode" :to="`/inventory/labels?item=${record.id}`">Labels</UButton>
      </div>
    </template>
  </section>
</template>

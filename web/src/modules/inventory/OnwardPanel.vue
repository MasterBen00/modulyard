<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'

/** Goods on a receipt that customers already wait for, so nobody puts them away first. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Onward { delivery: string; contact: string | null; order: string | null; date: string; urgent: boolean; item: string; name: string; unit: string; quantity: string }
const { data } = useQuery({ queryKey: computed(() => ['list', 'onward', props.record.id, props.record.version]), queryFn: () => get<Onward[]>(`/api/inventory/receipts/${props.record.id}/onward`), enabled: () => can('inventory.delivery.view') })
</script>

<template>
  <section v-if="data?.length" class="panel p-4 text-sm" aria-label="Goes straight on">
    <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-forward" class="size-4 text-quiet" />Goes straight on</h2>
    <p class="mt-1 text-quiet">Customers wait for these. Keep them at the door instead of putting them away.</p>
    <ul class="mt-2 divide-y divide-line">
      <li v-for="(r, i) in data" :key="i" class="flex flex-wrap items-baseline justify-between gap-x-3 py-2">
        <span class="font-medium">{{ formatNumber(r.quantity) }} {{ r.unit }} {{ r.name }}</span>
        <RouterLink :to="`/r/inventory.delivery/${r.delivery}`" class="link">{{ [r.contact, r.order].filter(Boolean).join(', ') || 'Delivery' }}</RouterLink>
        <span class="w-full text-quiet">Leaves {{ formatDate(r.date) }}{{ r.urgent ? ', urgent' : '' }}</span>
      </li>
    </ul>
  </section>
</template>

<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatMoney, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Low { item: string; name: string; quantity: string; price: string; cost: string; margin: string; least: string }
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'low', props.record.version]), queryFn: () => get<{ count: number; items: Low[] }>(`/api/catalogue/price-lists/${props.record.id}/low`), enabled: can('catalogue.cost.view') })
</script>

<template>
  <section v-if="data?.count || record.values.state !== 'ACTIVE'" class="panel p-4 text-sm" aria-label="Margin">
    <h2 class="font-semibold">Margin</h2>
    <p v-if="record.values.state === 'WAITING'" class="mt-1">These prices are not used yet. They wait for approval.</p>
    <p v-else-if="record.values.state === 'REFUSED'" class="mt-1 text-bad">These prices were not approved, so they are not used. Change them to ask again.</p>
    <template v-if="data?.count">
      <p class="mt-1 text-quiet">{{ data.count === 1 ? 'One price leaves' : `${data.count} prices leave` }} less than the least margin of the category{{ data.count > data.items.length ? `. The worst ${data.items.length} are` : '' }}:</p>
      <ul class="mt-3 max-h-80 space-y-2 overflow-y-auto">
        <li v-for="(l, i) in data.items" :key="i"><RouterLink :to="`/r/catalogue.item/${l.item}`" class="link break-words">{{ l.name }}</RouterLink><span v-if="Number(l.quantity) > 1" class="text-quiet">, from {{ formatNumber(l.quantity) }}</span><span class="block text-quiet">{{ formatMoney(l.price) }}, cost {{ formatMoney(l.cost) }}: <span class="text-bad">{{ formatNumber(l.margin) }}%</span> instead of {{ formatNumber(l.least) }}%</span></li>
      </ul>
    </template>
  </section>
</template>

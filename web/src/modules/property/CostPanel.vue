<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatMoney, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import PicturesPanel from './PicturesPanel.vue'

/** Who pays how much of a shared cost, and why, before and after it is charged. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Part { unit: string; name: string; contact: string; person: string; lease: string | null; weight: string; amount: string; owner: boolean; days: number | null }
const { data, error } = useQuery({
  queryKey: computed(() => ['property', 'cost', props.record.id, props.record.version]), retry: false, placeholderData: keepPreviousData, enabled: computed(() => props.record.values.state !== 'CANCELLED'),
  queryFn: () => get<{ rule: string; measure: string; all: string; parts: Part[]; done: boolean }>(`/api/property/costs/${props.record.id}`),
})
</script>

<template>
  <section v-if="record.values.state !== 'CANCELLED'" class="panel p-4 text-sm" aria-label="Who pays">
    <h2 class="font-semibold">Who pays</h2>
    <p v-if="error" role="alert" class="mt-2 text-bad">{{ error.message }}</p>
    <template v-else-if="data">
      <p class="mt-1 text-quiet">{{ data.rule }}, {{ formatNumber(data.all) }} {{ data.measure }} in all. {{ data.done ? 'Everyone was charged.' : 'Nobody is charged yet.' }}</p>
      <ul class="mt-3 divide-y divide-line border-y border-line">
        <li v-for="(p, i) in data.parts" :key="i" class="flex justify-between gap-3 py-2">
          <span class="min-w-0"><component :is="p.lease && can('property.lease.view') ? 'RouterLink' : 'span'" :to="`/r/property.lease/${p.lease}`" :class="p.lease && can('property.lease.view') ? 'link' : 'font-medium'">{{ p.person }}</component><span class="block text-xs text-quiet">{{ p.name }}{{ p.owner ? ', owner' : '' }}{{ p.days ? `, ${p.days} days` : '' }}, {{ formatNumber(p.weight) }} {{ data.measure }}</span></span>
          <span class="shrink-0 tabular-nums">{{ formatMoney(p.amount) }}</span>
        </li>
      </ul>
      <div class="mt-2 flex justify-between gap-3 font-medium"><span>Together</span><span class="tabular-nums">{{ formatMoney(record.values.amount as string) }}</span></div>
    </template>
  </section>
  <PicturesPanel :type :record />
</template>

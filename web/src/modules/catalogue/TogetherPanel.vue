<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatNumber } from '../../core/format'

/** What customers buy with this item. */
const props = defineProps<{ id: string }>()
const { data } = useQuery({ queryKey: computed(() => ['bought-together', props.id]), queryFn: () => get<{ id: string; name: string; times: number; of: number }[]>(`/api/catalogue/items/${props.id}/together`) })
</script>

<template>
  <section v-if="data?.length" class="panel p-4 text-sm" aria-label="Often bought together">
    <h2 class="mb-1 font-semibold">Often bought together</h2>
    <p class="text-quiet">Of the sales with this item in the last 12 months, how many had the other one too.</p>
    <ul class="mt-2 divide-y divide-line"><li v-for="o in data" :key="o.id" class="flex justify-between gap-3 py-2"><RouterLink :to="`/r/catalogue.item/${o.id}`" class="link min-w-0 truncate">{{ o.name }}</RouterLink><span class="shrink-0 tabular-nums" :title="`${o.times} of ${o.of} sales`">{{ formatNumber((o.times * 100) / o.of, 0) }}%</span></li></ul>
  </section>
</template>

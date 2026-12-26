<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { formatMoment, formatNumber } from '../../core/format'

/** How warm it was in the vehicle while this job was in it. */
const props = defineProps<{ job: string; version: number }>()
interface Ride { range: string | null; lowest: string | null; highest: string | null; outside: number; readings: { at: string; celsius: string; outside: boolean }[] }
const { data } = useQuery({ queryKey: ['side', 'delivery.job', props.job, 'temperatures', props.version], queryFn: () => get<Ride>(`/api/delivery/jobs/${props.job}/temperatures`), refetchInterval: 60_000 })
</script>

<template>
  <section v-if="data && (data.range || data.readings.length)" class="panel p-4 text-sm" aria-label="Temperature">
    <h2 class="font-semibold">Temperature</h2>
    <p v-if="data.range" class="mt-1">Must stay {{ data.range }}.</p>
    <p v-if="!data.readings.length" class="mt-1 text-quiet">Nothing was measured yet.</p>
    <template v-else>
      <p class="mt-1" :class="data.outside ? 'font-medium text-bad' : 'text-quiet'">Between {{ formatNumber(data.lowest!) }} and {{ formatNumber(data.highest!) }} °C on the way{{ data.outside ? `, ${data.outside === 1 ? 'once' : `${data.outside} times`} outside of it` : '' }}.</p>
      <ul class="mt-3 max-h-48 space-y-1.5 overflow-y-auto"><li v-for="r in data.readings" :key="r.at" class="flex justify-between gap-3"><span class="text-quiet">{{ formatMoment(r.at) }}</span><span class="tabular-nums" :class="r.outside && 'font-medium text-bad'">{{ formatNumber(r.celsius) }} °C</span></li></ul>
    </template>
  </section>
</template>

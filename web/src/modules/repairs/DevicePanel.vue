<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { post } from '../../core/api'
import { formatDate, formatMoment, formatMoney, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { OUTCOMES, STATES, many } from './kit'

/** Everything that was ever done to this thing, and its next service. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const { data: jobs } = useQuery({ queryKey: ['side', 'repair-device', props.record.id], queryFn: () => post<{ rows: Rec[] }>('/api/records/repairs.job/find', { filters: [{ field: 'deviceId', operator: 'is', value: props.record.id }], sort: '-number', size: 50 }), enabled: can('repairs.job.view') })
const spent = computed(() => (jobs.value?.rows ?? []).filter((j) => ['READY', 'RETURNED'].includes(String(j.values.state))).reduce((n, j) => n + Number(j.values.total ?? 0), 0))
</script>

<template>
  <section v-if="record.values.serviceOn || record.values.serviceMeter" class="panel p-4 text-sm" aria-label="Next service"><h2 class="font-semibold">Next service</h2><p v-if="record.values.serviceOn" class="mt-1">{{ formatDate(record.values.serviceOn as string) }}</p><p v-if="record.values.serviceMeter" class="mt-1">At {{ formatNumber(record.values.serviceMeter as string) }}{{ record.values.meter ? `, now ${formatNumber(record.values.meter as string)}` : '' }}</p></section>
  <section v-if="jobs" class="panel p-4 text-sm" aria-label="Repairs"><h2 class="font-semibold">Repairs</h2><p v-if="!jobs.rows.length" class="mt-2 text-quiet">It was never here.</p><p v-else class="mt-1 text-quiet">{{ many(jobs.rows.length, 'repair') }}{{ spent ? `, ${formatMoney(spent)} together` : '' }}</p>
    <ul class="mt-2 divide-y divide-line"><li v-for="j in jobs.rows" :key="j.id" class="py-2"><RouterLink :to="`/r/repairs.job/${j.id}`" class="link font-medium">{{ j.values.number }}</RouterLink><span class="text-quiet">, {{ j.values.outcome && j.values.outcome !== 'FIXED' ? OUTCOMES[String(j.values.outcome)] : STATES[String(j.values.state)] }}{{ j.values.receivedAt ? `, ${formatMoment(j.values.receivedAt as string)}` : '' }}</span><span class="block">{{ j.values.problem }}</span></li></ul></section>
</template>

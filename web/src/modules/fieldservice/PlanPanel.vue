<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { post } from '../../core/api'
import { formatDate, formatMoment } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import RunningBill from '../accounting/RunningBill.vue'
import { STATES } from './kit'

/** The visits a plan made, and what it charged. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const { data: visits } = useQuery({ queryKey: ['side', 'fieldservice.plan', props.record.id], queryFn: () => post<{ rows: Rec[] }>('/api/records/fieldservice.visit/find', { filters: [{ field: 'planId', operator: 'is', value: props.record.id }], sort: '-number', size: 12 }), enabled: can('fieldservice.visit.view') })
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Visits of this plan"><h2 class="font-semibold">Visits of this plan</h2>
    <p v-if="record.values.state === 'ACTIVE' && record.values.nextOn" class="mt-1 text-quiet">The next one is made by itself in time for {{ formatDate(record.values.nextOn as string) }}.</p>
    <ul class="mt-2 divide-y divide-line"><li v-for="x in visits?.rows" :key="x.id" class="py-2"><RouterLink :to="`/r/fieldservice.visit/${x.id}`" class="link">{{ x.values.number }}</RouterLink><span class="text-quiet">, {{ STATES[String(x.values.state)]?.toLowerCase() }}{{ x.values.startsAt ? `, ${formatMoment(x.values.startsAt as string)}` : x.values.dueOn ? `, by ${formatDate(x.values.dueOn as string)}` : '' }}</span></li></ul></section>
  <RunningBill type="fieldservice.plan" :id="record.id" title="Bill" empty="Each time the plan is charged, it shows up here and waits for an invoice." />
</template>

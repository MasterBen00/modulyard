<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import RunningBill from '../accounting/RunningBill.vue'
import { STATES } from './kit'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Found { rows: Rec[]; total?: number }
const { data } = useQuery({ queryKey: computed(() => ['side', 'group', props.record.id]), queryFn: () => post<Found>('/api/records/hotel.reservation/find', { filters: [{ field: 'groupId', operator: 'is', value: props.record.id }], sort: 'number', size: 200 }) })
const kept = computed(() => ((props.record.values.rooms as { rooms: number }[] | undefined) ?? []).reduce((sum, l) => sum + Number(l.rooms), 0))
const here = computed(() => data.value?.rows.filter((r) => r.values.state !== 'CANCELLED') ?? [])
</script>

<template>
  <section v-if="data" class="panel p-4 text-sm" aria-label="Rooms of the group">
    <h2 class="font-semibold">Rooms of the group</h2>
    <p class="mt-1 text-quiet">{{ here.length }} of {{ kept }} rooms have a reservation. Type the names of the guests on them.</p>
    <ul v-if="here.length" class="mt-2 divide-y divide-line"><li v-for="r in here" :key="r.id" class="flex flex-wrap justify-between gap-2 py-1.5"><RouterLink :to="`/r/hotel.reservation/${r.id}`" class="link">{{ r.values.guest || r.values.number }}</RouterLink><span class="text-quiet">{{ r.labels.roomId ? `Room ${r.labels.roomId}` : r.labels.typeId }}, {{ STATES[String(r.values.state)] }}</span></li></ul>
  </section>
  <RunningBill type="hotel.stay_group" :id="record.id" title="Bill of the group" :empty="record.values.pays === 'NOTHING' ? 'Each guest pays their own stay. You can add things the group pays, such as a meeting room.' : 'What the group pays appears here when each day is closed.'" />
</template>

<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { clock } from './stops'
import type { Route } from './types'

const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: computed(() => ['delivery', 'route', props.record.id, props.record.version]), queryFn: () => get<Route>(`/api/delivery/routes/${props.record.id}`) })
</script>

<template>
  <section v-if="data" class="panel p-4 text-sm" aria-label="Stops">
    <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Stops</h2><RouterLink v-if="can('delivery.plan')" class="link" :to="`/delivery/board?day=${record.values.date}`">Board</RouterLink></div>
    <p class="mt-1 text-quiet">{{ clock(data.start) }} to {{ clock(data.end) }}, {{ formatNumber(data.km) }} km · {{ data.road ? 'Road estimate' : 'Straight-line estimate' }}</p>
    <p v-for="w in data.warnings" :key="w" class="mt-2 flex gap-1.5"><UIcon name="i-lucide-triangle-alert" class="mt-0.5 size-4 shrink-0 text-warning" />{{ w }}</p>
    <ol class="mt-3 divide-y divide-line border-t border-line"><li v-for="(s, i) in data.stops" :key="s.id" class="flex gap-2 py-2"><span class="w-5 shrink-0 text-quiet tabular-nums">{{ i + 1 }}</span><RouterLink :to="`/r/delivery.job/${s.job}`" class="min-w-0 flex-1 truncate hover:underline">{{ s.recipient }}</RouterLink><UIcon v-if="s.state === 'DONE'" name="i-lucide-check" class="mt-0.5 size-4 text-success" /><UIcon v-else-if="s.state === 'FAILED'" name="i-lucide-x" class="mt-0.5 size-4 text-bad" /><span class="text-quiet tabular-nums">{{ clock(s.finishedAt ?? s.eta) }}</span></li></ol>
    <p v-if="!data.stops.length" class="mt-2 text-quiet">There is nothing on this route.</p>
  </section>
</template>

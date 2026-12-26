<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'

/** Why this customer has this score, worked out now. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface View { score: number; health: 'GOOD' | 'WATCH' | 'RISK'; reasons: { text: string; points: number }[] }
const { data } = useQuery({ queryKey: computed(() => ['crm', 'care', props.record.id, props.record.version]), queryFn: () => get<View>(`/api/m/crm/care/${props.record.id}`) })
const LEVELS = { GOOD: { title: 'Good', color: 'success' }, WATCH: { title: 'Watch', color: 'warning' }, RISK: { title: 'At risk', color: 'error' } } as const
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Health">
    <h2 class="font-semibold">Health</h2>
    <USkeleton v-if="!data" class="mt-3 h-16" aria-label="Loading" />
    <template v-else>
      <p class="mt-2 flex items-center gap-3"><span class="text-2xl font-semibold tabular-nums">{{ data.score }}</span><span class="text-quiet">of 100</span><UBadge :color="LEVELS[data.health].color" variant="subtle">{{ LEVELS[data.health].title }}</UBadge></p>
      <ul v-if="data.reasons.length" class="mt-3 space-y-1.5"><li v-for="r in data.reasons" :key="r.text" class="flex justify-between gap-3"><span class="min-w-0 break-words">{{ r.text }}</span><span class="shrink-0 tabular-nums text-bad">−{{ r.points }}</span></li></ul>
      <p v-else class="mt-2 text-quiet">Nothing speaks against them.</p>
    </template>
  </section>
</template>

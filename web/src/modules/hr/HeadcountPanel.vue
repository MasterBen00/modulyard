<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatNumber } from '../../core/format'
import type { Rec } from '../../core/records/types'

const props = defineProps<{ record: Rec }>()
const { data, error } = useQuery({
  queryKey: computed(() => ['hr', 'headcount', props.record.id, props.record.version]),
  queryFn: () => get<{ limit: number; workforce: number; seatsCommitted: number }>(`/api/hr/headcount/${props.record.id}`),
  retry: false,
})
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Headcount">
    <h2 class="font-semibold">Headcount</h2>
    <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
    <dl v-else-if="data" class="grid grid-cols-2 gap-3 tabular-nums">
      <div><dt class="text-quiet">Approved headcount</dt><dd>{{ formatNumber(data.limit) }}</dd></div>
      <div><dt class="text-quiet">Current workforce</dt><dd>{{ formatNumber(data.workforce) }}</dd></div>
      <div><dt class="text-quiet">Committed places</dt><dd>{{ formatNumber(data.seatsCommitted) }}</dd></div>
      <div><dt class="text-quiet">Uncommitted places</dt><dd>{{ formatNumber(data.limit - data.workforce - data.seatsCommitted) }}</dd></div>
    </dl>
  </section>
</template>

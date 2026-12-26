<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../api'
import { formatMoment } from '../format'

/** Shows which values came from an outside service. Most records have none, and then nothing is shown. */
const props = defineProps<{ type: string; id: string; version: number }>()
interface Origin { field: string; service: string; from: string | null; rule: string; at: string; ours: boolean }
const { data } = useQuery({ queryKey: computed(() => ['origin', props.type, props.id, props.version]), queryFn: () => get<Origin[]>(`/api/connections/origin/${props.type}/${props.id}`) })
</script>

<template>
  <section v-if="data?.length" class="panel p-4 text-sm" aria-label="From outside">
    <h2 class="font-semibold">From {{ data[0]!.service }}</h2>
    <p class="mt-1 text-quiet">Last read {{ formatMoment(data[0]!.at) }}</p>
    <ul class="mt-3 space-y-2">
      <li v-for="o in data" :key="o.field + o.service"><span class="font-medium">{{ o.field }}</span><template v-if="o.from"> from "{{ o.from }}"</template><span class="block text-quiet">{{ o.ours ? 'Changed here since. Your value stays.' : `${o.rule}.` }}</span></li>
    </ul>
  </section>
</template>

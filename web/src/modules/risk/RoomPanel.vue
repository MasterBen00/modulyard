<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatMoment } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'

const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'visits', props.record.version]), queryFn: () => get<{ at: string; file: string | null }[]>(`/api/risk/rooms/${props.record.id}/visits`) })
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Visits">
    <h2 class="font-semibold">What they looked at</h2>
    <p v-if="!data?.length" class="mt-2 text-quiet">Nobody came in yet. The address is only in the email, and closing the room ends it.</p>
    <ul v-else class="mt-2 max-h-80 divide-y divide-line overflow-y-auto">
      <li v-for="(v, i) in data" :key="i" class="flex justify-between gap-3 py-2"><span class="min-w-0 break-words">{{ v.file ? `Took ${v.file}` : 'Opened the page' }}</span><span class="shrink-0 text-quiet">{{ formatMoment(v.at) }}</span></li>
    </ul>
  </section>
</template>

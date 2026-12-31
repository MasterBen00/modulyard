<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatDate } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'

/** Everything that belongs to one order. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Item { type: string; id: string; title: string; number: string; state: string | null; date: string | null }
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'documents', props.record.version]), queryFn: () => get<Item[]>(`/api/accounting/order-documents/${props.type.key}/${props.record.id}`) })
</script>

<template>
  <section v-if="data?.length" class="panel p-4 text-sm" aria-label="Made from this">
    <h2 class="mb-2 font-semibold">Made from this</h2>
    <ul class="divide-y divide-line"><li v-for="d in data" :key="d.id"><RouterLink :to="`/r/${d.type}/${d.id}`" class="group flex items-start justify-between gap-3 py-2"><span class="min-w-0"><span class="block font-medium group-hover:underline">{{ d.title }}</span><span class="text-quiet">{{ d.number }}<template v-if="d.date">, {{ formatDate(d.date) }}</template></span></span><span class="shrink-0 text-quiet">{{ d.state }}</span></RouterLink></li></ul>
  </section>
</template>

<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get, post } from '../../core/api'
import { formatMoney, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { attempt } from '../../core/ui/toast'

/** What else to offer while the quote or order is still a draft. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Idea { item: string; name: string; why: string; price: string | null; available: string | null; instead: string | null; insteadOf: string | null }
const client = useQueryClient()
const road = computed(() => `/api/sales/suggestions/${props.type.key}/${props.record.id}`)
const { data } = useQuery({ queryKey: computed(() => ['sales-ideas', props.record.id, props.record.version]), queryFn: () => get<Idea[]>(road.value), enabled: computed(() => props.record.values.state === 'DRAFT') })
async function use(idea: Idea) {
  await attempt(() => post(road.value, { item: idea.item, instead: idea.instead, version: props.record.version }), idea.instead ? 'Replaced' : 'Added')
  await client.invalidateQueries()
}
</script>

<template>
  <div v-if="record.values.state === 'DRAFT' && data?.length" class="border-t border-line pt-4">
    <h2 class="mb-2 font-semibold">You could also offer</h2>
    <ul class="divide-y divide-line">
      <li v-for="idea in data" :key="idea.item" class="flex items-start justify-between gap-3 py-2.5 first:pt-0">
        <div class="min-w-0">
          <p class="font-medium break-words">{{ idea.name }}<span v-if="idea.price" class="font-normal text-quiet"> · {{ formatMoney(idea.price) }}</span></p>
          <p class="text-quiet">{{ idea.why }}<template v-if="idea.available !== null">. {{ formatNumber(idea.available) }} free in stock</template></p>
        </div>
        <UButton size="sm" color="neutral" variant="outline" :label="idea.instead ? 'Replace' : 'Add'" :aria-label="idea.instead ? `Replace ${idea.insteadOf} with ${idea.name}` : `Add ${idea.name}`" @click="use(idea)" />
      </li>
    </ul>
  </div>
</template>

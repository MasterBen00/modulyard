<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get, post } from '../../core/api'
import { formatMoment } from '../../core/format'
import PageTest from './PageTest.vue'
import { attempt } from '../../core/ui/toast'
import type { Rec, RecordType } from '../../core/records/types'

const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: computed(() => ['website-page', props.record.id, props.record.version]), queryFn: () => get<{ page: { blocks: unknown[] }; url: string | null; canEdit: boolean }>(`/api/website/pages/${props.record.id}`) })
const cache = useQueryClient()
const { data: versions } = useQuery({ queryKey: computed(() => ['website-page-versions', props.record.id, props.record.version]), queryFn: () => get<{ id: string; at: string; by: string | null; title: string }[]>(`/api/website/pages/${props.record.id}/versions`) })
async function bringBack(id: string) {
  await attempt(() => post(`/api/website/pages/${props.record.id}/versions/${id}/restore`), 'Brought back as a draft. Publish it to put it online.')
  await cache.invalidateQueries()
}
</script>

<template>
  <section v-if="!record.archived" class="panel space-y-3 p-4 text-sm" aria-label="Content">
    <h2 class="font-semibold">Content</h2>
    <p v-if="data && !data.page.blocks.length" class="text-quiet">This page is still empty. Add text, pictures and more.</p>
    <div class="flex flex-wrap gap-2">
      <UButton :to="`/website/pages/${record.id}`" icon="i-lucide-pencil-ruler">{{ data?.canEdit === false ? 'Look at the page' : 'Edit the page' }}</UButton>
      <UButton v-if="data?.url" :to="data.url" target="_blank" color="neutral" variant="outline" icon="i-lucide-external-link">Open online</UButton>
    </div>
    <details v-if="versions?.length">
      <summary class="cursor-pointer font-medium">Earlier versions ({{ versions.length }})</summary>
      <ul class="mt-2 divide-y divide-line">
        <li v-for="(v, i) in versions" :key="v.id" class="flex items-center justify-between gap-3 py-2">
          <span class="min-w-0"><span class="block truncate">{{ v.title }}</span><span class="text-quiet">{{ formatMoment(v.at) }}{{ v.by ? `, ${v.by}` : '' }}</span></span>
          <span v-if="i === 0 && record.values.state === 'LIVE'" class="shrink-0 text-quiet">Online now</span>
          <UButton v-else-if="data?.canEdit" size="sm" color="neutral" variant="outline" :aria-label="`Bring back ${formatMoment(v.at)}`" @click="bringBack(v.id)">Bring back</UButton>
        </li>
      </ul>
    </details>
  </section>
  <PageTest :record="record" />
</template>

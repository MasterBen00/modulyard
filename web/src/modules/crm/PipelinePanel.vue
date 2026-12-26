<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { post, put } from '../../core/api'
import { formatNumber } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'
import { useRefresh } from './refresh'

const props = defineProps<{ type: RecordType; record: Rec }>()
const refresh = useRefresh()
const { data } = useQuery({ queryKey: computed(() => ['crm', 'pipeline', props.record.id]), queryFn: () => post<{ rows: Rec[] }>('/api/records/crm.stage/find', { filters: [{ field: 'pipelineId', operator: 'is', value: props.record.id }], sort: 'position', size: 200 }) })
const movable = computed(() => can('crm.stage.edit') && props.type.canEdit)
async function move(from: number, by: number) {
  const ids = data.value!.rows.map((r) => r.id)
  ids.splice(from + by, 0, ...ids.splice(from, 1))
  await attempt(() => put(`/api/m/crm/pipelines/${props.record.id}/order`, { stages: ids }))
  await refresh()
}
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Stages">
    <h2 class="mb-2 font-semibold">Stages</h2>
    <USkeleton v-if="!data" class="h-24" aria-label="Loading" />
    <p v-else-if="!data.rows.length" class="text-quiet">Add the steps a deal goes through, first to last.</p>
    <ol v-else class="divide-y divide-line">
      <li v-for="(s, i) in data.rows" :key="s.id" class="flex items-center gap-1 py-1.5">
        <RouterLink :to="`/r/crm.stage/${s.id}`" class="link min-w-0 flex-1 truncate">{{ s.values.label }}</RouterLink><span class="px-2 text-quiet tabular-nums">{{ formatNumber(s.values.chance as string) }}%</span>
        <template v-if="movable">
          <UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-arrow-up" :aria-label="`Move ${s.values.label} up`" :disabled="!i" @click="move(i, -1)" />
          <UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-arrow-down" :aria-label="`Move ${s.values.label} down`" :disabled="i === data.rows.length - 1" @click="move(i, 1)" />
        </template>
      </li>
    </ol>
    <div class="mt-3 flex flex-wrap gap-2">
      <UButton v-if="can('crm.stage.create') && !record.archived" color="neutral" variant="outline" icon="i-lucide-plus" :to="newWith('crm.stage', { pipelineId: record.id }, { pipelineId: String(record.values.name) })">Add stage</UButton>
      <UButton color="neutral" variant="outline" icon="i-lucide-square-kanban" :to="`/r/crm.deal?pipeline=${record.id}`">Open board</UButton>
    </div>
  </section>
</template>

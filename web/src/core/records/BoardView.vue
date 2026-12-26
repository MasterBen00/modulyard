<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { post, put } from '../api'
import { formatNumber } from '../format'
import { attempt } from '../ui/toast'
import { show, type Field, type ListState, type Rec, type RecordType } from './types'

const props = defineProps<{ type: RecordType; field: Field; columns: Field[]; query: Omit<ListState, 'columns' | 'view' | 'by'> }>()
const client = useQueryClient()
const SIZE = 50
const stages = computed(() => [...props.field.choices, ...(props.field.required ? [] : [{ value: null, title: 'Not set' }])])
const { data, error } = useQuery({
  queryKey: computed(() => ['list', props.type.key, 'board', props.field.name, props.query]),
  queryFn: () => Promise.all(stages.value.map((s) => post<{ rows: Rec[]; total: number }>(`/api/records/${props.type.key}/find`, { ...props.query, size: SIZE, filters: [...props.query.filters, { field: props.field.name, operator: 'is', value: s.value }] }))),
})
const movable = computed(() => props.type.canEdit && !props.field.readOnly && !props.query.archived)
const extra = computed(() => props.columns.filter((c) => c.name !== props.field.name && c.name !== props.type.nameField).slice(0, 3))
const dragged = ref<Rec | null>(null)
async function move(row: Rec | null, value: string | null) {
  dragged.value = null
  if (!row || (row.values[props.field.name] ?? null) === value) return
  await attempt(() => put(`/api/records/${props.type.key}/${row.id}`, { version: row.version, values: { [props.field.name]: value } }))
  await client.invalidateQueries({ queryKey: ['list', props.type.key] })
}
</script>

<template>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <div v-else class="flex gap-4 overflow-x-auto pb-3">
    <section v-for="(stage, i) in stages" :key="String(stage.value)" class="w-72 shrink-0 rounded-xl bg-raised/70 p-3" :aria-label="stage.title" @dragover.prevent @drop.prevent="move(dragged, stage.value)">
      <h2 class="mb-3 flex justify-between text-sm font-semibold">{{ stage.title }}<UBadge color="neutral" variant="outline" class="rounded-full bg-panel tabular-nums">{{ formatNumber(data?.[i]?.total ?? 0) }}</UBadge></h2>
      <ul class="space-y-2">
        <li v-for="row in data?.[i]?.rows" :key="row.id" class="panel p-3 text-sm transition-shadow hover:shadow-md" :draggable="movable" :class="movable && 'cursor-grab'" @dragstart="dragged = row" @dragend="dragged = null">
          <RouterLink :to="`/r/${type.key}/${row.id}`" class="font-medium break-words hover:underline" draggable="false">{{ row.labels[type.nameField] ?? row.values[type.nameField] }}</RouterLink>
          <p v-for="c in extra.filter((x) => show(x, row.values[x.name], row.labels[x.name]))" :key="c.name" class="truncate text-quiet">{{ show(c, row.values[c.name], row.labels[c.name]) }}</p>
          <select v-if="movable" class="input mt-2" :aria-label="`Move ${row.values[type.nameField]}`" :value="stage.value ?? ''" @change="move(row, ($event.target as HTMLSelectElement).value || null)"><option v-for="s in stages" :key="String(s.value)" :value="s.value ?? ''">{{ s.title }}</option></select>
        </li>
      </ul>
      <p v-if="(data?.[i]?.total ?? 0) > SIZE" class="mt-2 text-sm text-quiet">The first {{ SIZE }} are shown.</p>
    </section>
  </div>
</template>

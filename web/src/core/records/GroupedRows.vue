<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { post } from '../api'
import { formatNumber } from '../format'
import CellValue from './CellValue.vue'
import { headingOf, isNumber, show, type Field, type Group, type ListState, type Rec, type RecordType } from './types'

/** Groups open one at a time, so long lists stay quick. */
const props = defineProps<{ type: RecordType; field: Field; columns: Field[]; query: Omit<ListState, 'columns' | 'view' | 'by'> }>()
const open = ref<unknown>()
const isOpen = ref(false)
const groups = useQuery({ queryKey: computed(() => ['list', props.type.key, 'groups', props.field.name, props.query]), queryFn: () => post<Group[]>(`/api/records/${props.type.key}/groups`, { query: props.query, field: props.field.name }) })
const rows = useQuery({
  queryKey: computed(() => ['list', props.type.key, 'group', props.field.name, open.value, props.query]),
  queryFn: () => post<{ rows: Rec[]; total: number }>(`/api/records/${props.type.key}/find`, { ...props.query, size: 200, filters: [...props.query.filters, { field: props.field.name, operator: 'is', value: open.value }] }),
  enabled: isOpen,
})
const same = (value: unknown) => isOpen.value && open.value === value
function toggle(value: unknown) {
  if (same(value)) return void (isOpen.value = false)
  open.value = value
  isOpen.value = true
}
</script>

<template>
  <p v-if="groups.error.value" role="alert" class="panel p-5 text-bad">{{ groups.error.value.message }}</p>
  <div v-else class="panel divide-y divide-line">
    <section v-for="g in groups.data.value" :key="String(g.value)">
      <button type="button" class="flex w-full items-center justify-between gap-3 px-4 py-3 text-left text-sm hover:bg-raised" :aria-expanded="same(g.value)" @click="toggle(g.value)">
        <UIcon name="i-lucide-chevron-right" class="size-4 text-quiet transition-transform" :class="same(g.value) && 'rotate-90'" /><span class="mr-auto font-medium">{{ show(field, g.value, g.label ?? undefined) || 'Not set' }}</span><UBadge color="neutral" variant="outline" class="rounded-full bg-panel tabular-nums">{{ formatNumber(g.count) }}</UBadge>
      </button>
      <div v-if="same(g.value)" class="overflow-x-auto border-t border-line">
        <table class="table">
          <thead><tr><th v-for="c in columns" :key="c.name" scope="col" :class="isNumber(c) && 'text-right'">{{ headingOf(c) }}</th></tr></thead>
          <tbody><tr v-for="row in rows.data.value?.rows" :key="row.id"><td v-for="(c, i) in columns" :key="c.name" class="max-w-80 truncate" :class="isNumber(c) && 'text-right tabular-nums'"><RouterLink v-if="i === 0" :to="`/r/${type.key}/${row.id}`" class="font-medium hover:underline">{{ show(c, row.values[c.name], row.labels[c.name]) || 'No name' }}</RouterLink><CellValue v-else :field="c" :value="row.values[c.name]" :label="row.labels[c.name]" /></td></tr></tbody>
        </table>
        <p v-if="(rows.data.value?.total ?? 0) > 200" class="px-4 py-3 text-sm text-quiet">The first 200 are shown. Add a filter to see others.</p>
      </div>
    </section>
    <UEmpty v-if="groups.data.value?.length === 0" variant="naked" icon="i-lucide-rows-3" title="Nothing to show" />
  </div>
</template>

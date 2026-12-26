<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { post } from '../api'
import { today } from '../format'
import { monthDays } from './month'
import type { Field, ListState, Rec, RecordType } from './types'

const props = defineProps<{ type: RecordType; field: Field; query: Omit<ListState, 'columns' | 'view' | 'by'> }>()
const month = ref(today().slice(0, 7))
const days = computed(() => monthDays(month.value))
const title = computed(() => new Intl.DateTimeFormat('en', { month: 'long', year: 'numeric', timeZone: 'UTC' }).format(new Date(`${month.value}-01T00:00:00Z`)))
const { data, error } = useQuery({
  queryKey: computed(() => ['list', props.type.key, 'calendar', props.field.name, month.value, props.query]),
  queryFn: () => post<{ rows: Rec[]; total: number }>(`/api/records/${props.type.key}/find`, { ...props.query, size: 200, sort: props.field.name, filters: [...props.query.filters, { field: props.field.name, operator: 'at_least', value: days.value[0] }, { field: props.field.name, operator: 'at_most', value: days.value.at(-1) }] }),
  placeholderData: keepPreviousData,
})
const on = (day: string) => data.value?.rows.filter((r) => r.values[props.field.name] === day) ?? []
function move(by: number) {
  const next = new Date(`${month.value}-01T00:00:00Z`)
  next.setUTCMonth(next.getUTCMonth() + by)
  month.value = next.toISOString().slice(0, 7)
}
</script>

<template>
  <div class="mb-3 flex items-center gap-2">
    <h2 class="mr-auto text-lg font-semibold" aria-live="polite">{{ title }}</h2>
    <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Previous month" @click="move(-1)" /><UButton color="neutral" variant="outline"   @click="month = today().slice(0, 7)">Today</UButton><UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Next month" @click="move(1)" />
  </div>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <p v-if="(data?.total ?? 0) > 200" class="mb-2 text-sm text-quiet">The first 200 are shown. Add a filter to see others.</p>
  <ol class="panel overflow-hidden text-sm sm:grid sm:grid-cols-7">
    <li v-for="day in days" :key="day" class="min-h-24 border-b border-line p-2 sm:border-r" :class="[day.slice(0, 7) !== month && 'text-quiet', !on(day).length && 'max-sm:hidden']">
      <time :datetime="day" class="mb-1 block" :class="day === today() && 'font-semibold text-brand'">{{ new Intl.DateTimeFormat('en', { weekday: 'short', day: 'numeric', timeZone: 'UTC' }).format(new Date(`${day}T00:00:00Z`)) }}</time>
      <RouterLink v-for="r in on(day)" :key="r.id" :to="`/r/${type.key}/${r.id}`" class="mb-1 block truncate rounded-md bg-brand/10 px-2 py-1 font-medium text-brand hover:bg-brand/20">{{ r.labels[type.nameField] ?? r.values[type.nameField] }}</RouterLink>
    </li>
  </ol>
  <p v-if="data && !data.rows.length" class="mt-3 text-quiet">Nothing in this month.</p>
</template>

<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import PageHeader from '../../core/ui/PageHeader.vue'
import ShowMore from '../../core/ui/ShowMore.vue'
import { useFirst } from '../../core/ui/first'
import ChartNode, { type Person } from './ChartNode.vue'

const { data, error } = useQuery({ queryKey: ['hr', 'chart'], queryFn: () => get<Person[]>('/api/hr/chart') })
const search = ref('')
const shown = computed(() => {
  const all = data.value ?? []
  const wanted = search.value.trim().toLowerCase()
  if (!wanted) return new Set(all.map((p) => p.id))
  // Whoever matches, with everybody above them, so the place in the company stays visible.
  const keep = new Set<string>()
  for (const p of all) if ([p.name, p.position, p.department].some((t) => t?.toLowerCase().includes(wanted))) for (let at: Person | undefined = p; at && !keep.has(at.id); at = all.find((x) => x.id === at!.managerId)) keep.add(at.id)
  return keep
})
const people = computed(() => (data.value ?? []).filter((p) => shown.value.has(p.id)))
// Who works under whom, worked out once and not again for each person.
const under = computed(() => Map.groupBy(people.value, (p) => p.managerId ?? ''))
const top = computed(() => people.value.filter((p) => !p.managerId || !shown.value.has(p.managerId)))
const { shown: first, left, more } = useFirst(top, 50, search)
</script>

<template>
  <PageHeader title="Organisation chart" :note="data ? `${data.length} ${data.length === 1 ? 'person' : 'people'}` : undefined"><input v-model="search" type="search" class="input w-full sm:w-72" aria-label="Search people" placeholder="Name, position or department" /></PageHeader>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-72 rounded-xl" aria-label="Loading" />
  <UEmpty v-else-if="!people.length" class="panel py-14" variant="naked" icon="i-lucide-network" title="Nobody found" :description="data.length ? 'Try another word.' : 'Employees appear here under their managers.'" />
  <template v-else><ul class="space-y-2" aria-label="People"><ChartNode v-for="p in first" :key="p.id" :person="p" :under :all="people.length <= 300" :depth="0" /></ul><ShowMore :left @more="more" /></template>
</template>

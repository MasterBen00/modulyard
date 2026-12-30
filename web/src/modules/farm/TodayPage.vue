<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatMoment, formatNumber } from '../../core/format'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import GatherDialog from './GatherDialog.vue'
import HarvestDialog from './HarvestDialog.vue'
import TaskList from './TaskList.vue'
import WorkDialog from './WorkDialog.vue'
import { ago, many, part, type Bar, type Beast, type Group, type Task } from './kit'

/** What to do today, what can be harvested, where nobody may go in, and what the animals gave. */
interface Today { day: string; tasks: Task[]; ready: Bar[]; closed: { id: string; name: string; until: string }[]; herds: Group[]; births: Beast[]; areaUnit: string; started: boolean; canWork: boolean; canReap: boolean; canCare: boolean }
const client = useQueryClient()
const { data: t, error } = useQuery({ queryKey: ['farm', 'today'], queryFn: () => get<Today>('/api/farm/today'), refetchInterval: 120_000 })
const now = computed(() => t.value?.tasks.filter((x) => x.dueOn <= t.value!.day) ?? [])
const tomorrow = computed(() => t.value?.tasks.filter((x) => x.dueOn > t.value!.day) ?? [])
const doing = ref<Task | null>(null)
const reaping = ref<Bar | null>(null)
const gathering = ref<Group | null>(null)
async function done() { doing.value = null; reaping.value = null; gathering.value = null; await Promise.all(['farm', 'record', 'list', 'side'].map((k) => client.invalidateQueries({ queryKey: [k] }))) }
const waits = (b: Bar) => b.harvestFrom !== null && b.harvestFrom > t.value!.day
</script>

<template>
  <PageHeader title="Farm today"><UButton color="neutral" variant="outline" icon="i-lucide-calendar-range" to="/farm/year">Fields</UButton><UButton v-if="can('farm.task.create')" icon="i-lucide-plus" to="/r/farm.task/new">Plan work</UButton></PageHeader>
  <p v-if="error && !t" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!t" class="h-96 rounded-xl" aria-label="Loading" />
  <div v-else class="space-y-5 text-sm">
    <section v-if="!t.started" class="panel flex flex-wrap items-center justify-between gap-3 border-brand p-4" aria-label="Start"><p>Begin with your fields or your animals.</p><span class="flex flex-wrap gap-2"><UButton v-if="can('farm.field.create')" to="/r/farm.field/new">Add a field</UButton><UButton v-if="can('farm.herd.create')" color="neutral" variant="outline" to="/r/farm.herd/new">Add animals</UButton></span></section>
    <section v-if="t.closed.length" class="rounded-lg border border-warning bg-warning/10 p-4" aria-label="Do not go in"><h2 class="font-semibold">Do not go in</h2><p v-for="c in t.closed" :key="c.id"><RouterLink :to="`/r/farm.field/${c.id}`" class="link">{{ c.name }}</RouterLink>, until {{ formatMoment(c.until) }}</p></section>
    <div class="grid grid-cols-1 items-start gap-5 lg:grid-cols-2">
      <section class="panel p-4" aria-label="To do"><h2 class="text-base font-semibold">To do</h2><p v-if="!now.length" class="mt-2 text-quiet">Nothing is left for today.</p><TaskList v-else :tasks="now" :can-work="t.canWork" places @done="doing = $event" /><template v-if="tomorrow.length"><h3 class="mt-3 border-t border-line pt-3 font-medium">Tomorrow</h3><TaskList :tasks="tomorrow" :can-work="t.canWork" places @done="doing = $event" /></template></section>
      <section class="panel p-4" aria-label="Harvest"><h2 class="text-base font-semibold">Harvest</h2><p v-if="!t.ready.length" class="mt-2 text-quiet">Nothing is ready in the next days.</p>
        <ul v-else class="mt-1 divide-y divide-line"><li v-for="b in t.ready" :key="b.id" class="flex items-start justify-between gap-3 py-2.5"><span class="min-w-0"><RouterLink :to="`/r/farm.planting/${b.id}`" class="link font-medium break-words">{{ b.title }}</RouterLink><span class="block text-quiet">{{ b.state === 'HARVEST' ? `${formatNumber(b.harvested)} ${b.unit} so far${part(b.harvested, b.expected) === null ? '' : `, ${part(b.harvested, b.expected)}% of what you expect`}` : `Ready ${ago(b.to!, t.day)}` }}</span><span v-if="waits(b)" class="block text-warning">Not before {{ formatDate(b.harvestFrom!) }}. {{ b.waitReason }}</span></span><UButton v-if="t.canReap && !waits(b)" size="sm" color="neutral" variant="outline" :aria-label="`Harvest: ${b.title}`" @click="reaping = b">Harvest</UButton></li></ul></section>
      <section v-if="t.herds.length" class="panel p-4" aria-label="Animals"><h2 class="text-base font-semibold">Animals</h2>
        <ul class="mt-1 divide-y divide-line"><li v-for="h in t.herds" :key="h.id" class="flex items-start justify-between gap-3 py-2.5"><span class="min-w-0"><RouterLink :to="`/r/farm.herd/${h.id}`" class="link font-medium break-words">{{ h.name }}</RouterLink><span class="block text-quiet">{{ many(h.heads, 'animal') }}{{ h.place ? `, ${h.place}` : '' }}</span><span v-if="h.item" class="block">Today {{ formatNumber(h.today) }} {{ h.unit }}</span><span v-if="h.milkFrom" class="block text-warning">Throw {{ h.itemName?.toLowerCase() ?? 'milk and eggs' }} away until {{ formatDate(h.milkFrom) }}</span><span v-else-if="h.apart.length" class="block text-warning">Keep apart: {{ h.apart.join(', ') }}</span></span><UButton v-if="t.canCare && h.item" size="sm" color="neutral" variant="outline" :aria-label="`Add ${h.itemName}: ${h.name}`" @click="gathering = h">Add {{ h.itemName?.toLowerCase() }}</UButton></li></ul></section>
      <section v-if="t.births.length" class="panel p-4" aria-label="Births"><h2 class="text-base font-semibold">Births</h2><ul class="mt-1 divide-y divide-line"><li v-for="a in t.births" :key="a.id" class="flex justify-between gap-3 py-2.5"><span class="min-w-0"><RouterLink :to="`/r/farm.animal/${a.id}`" class="link break-words">{{ a.tag }} {{ a.name }}</RouterLink><span class="block text-quiet">{{ a.herd }}</span></span><span class="shrink-0" :class="a.on! < t.day && 'text-bad'">{{ ago(a.on!, t.day) }}</span></li></ul></section>
    </div>
    <p v-if="t.canWork && t.started" class="text-quiet">Something was done that nobody planned? Write it down on the page of the planting, the field or the animals.</p>
    <WorkDialog v-if="doing" :task="doing" @close="doing = null" @done="done" />
    <HarvestDialog v-if="reaping" :bar="reaping" @close="reaping = null" @done="done" />
    <GatherDialog v-if="gathering" :group="gathering" @close="gathering = null" @done="done" />
  </div>
</template>

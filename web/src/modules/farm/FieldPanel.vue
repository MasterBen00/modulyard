<script setup lang="ts">
import { ref } from 'vue'
import { formatDate, formatMoment, formatMoney, formatNumber } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import TaskList from './TaskList.vue'
import WorkDialog from './WorkDialog.vue'
import { STATES, many, type Bar, type Group, type Task } from './kit'
import { useSide } from './side'

/** What grew on a field and grows now, its animals and its diary. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface View { areaUnit: string; free: string; closedUntil: string | null; plantings: Bar[]; tasks: Task[]; herds: Group[]; cost: string | null; canWork: boolean }
const { data: f, refresh } = useSide<View>('farm.field', props.record.id, `/api/farm/fields/${props.record.id}`)
const doing = ref<Task | null>(null)
const writing = ref(false)
async function done() { doing.value = null; writing.value = false; await refresh() }
</script>

<template>
  <template v-if="f">
    <section class="panel space-y-3 p-4 text-sm" aria-label="Now"><p v-if="f.closedUntil" class="rounded bg-warning/15 p-3">Do not go in until {{ formatMoment(f.closedUntil) }}.</p><p>{{ formatNumber(f.free) }} {{ f.areaUnit }} are free today.</p><p v-for="h in f.herds" :key="h.id"><RouterLink :to="`/r/farm.herd/${h.id}`" class="link">{{ h.name }}</RouterLink>, {{ many(h.heads, 'animal') }}</p><p v-if="f.cost !== null" class="flex justify-between gap-3">Cost in a year<b class="tabular-nums">{{ formatMoney(f.cost) }}</b></p>
      <div class="flex flex-wrap gap-2"><UButton v-if="can('farm.planting.create')" icon="i-lucide-sprout" :to="newWith('farm.planting', { fieldId: record.id }, { fieldId: String(record.values.name) })">Plan a planting</UButton><UButton v-if="f.canWork" color="neutral" variant="outline" @click="writing = true">Write down work</UButton></div></section>
    <section class="panel p-4 text-sm" aria-label="What grew here"><h2 class="font-semibold">What grew here</h2><p v-if="!f.plantings.length" class="mt-1 text-quiet">Nothing yet.</p><ul v-else class="divide-y divide-line"><li v-for="b in f.plantings" :key="b.id" class="flex justify-between gap-3 py-2"><span class="min-w-0"><RouterLink :to="`/r/farm.planting/${b.id}`" class="link break-words">{{ b.crop }}</RouterLink><span class="block text-quiet">{{ formatDate(b.from) }}{{ b.to ? ` to ${formatDate(b.to)}` : '' }}</span></span><span class="shrink-0 text-right">{{ STATES[b.state] }}<span class="block text-quiet">{{ formatNumber(b.area) }} {{ f.areaUnit }}</span></span></li></ul></section>
    <section v-if="f.tasks.length" class="panel p-4 text-sm" aria-label="Diary"><h2 class="font-semibold">Diary</h2><TaskList :tasks="f.tasks" :can-work="f.canWork" places @done="doing = $event" /></section>
    <WorkDialog v-if="doing" :task="doing" @close="doing = null" @done="done" />
    <WorkDialog v-if="writing" :field="record.id" :place="String(record.values.name)" @close="writing = false" @done="done" />
  </template>
</template>

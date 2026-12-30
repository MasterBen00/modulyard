<script setup lang="ts">
import { formatDate } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import TaskList from './TaskList.vue'
import type { Task } from './kit'
import { useSide } from './side'

/** A batch in the stock, back to the field it grew on. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Origin { harvest: string; planting: string; number: string; crop: string; field: string; sownOn: string | null; day: string; page: string | null; tasks: Task[] }
const { data } = useSide<Origin[]>('farm.lot', props.record.id, `/api/farm/lots/${props.record.id}`)
</script>

<template>
  <section v-for="o in data ?? []" :key="o.harvest" class="panel space-y-2 p-4 text-sm" aria-label="From the farm"><h2 class="font-semibold">From our farm</h2><p><RouterLink :to="`/r/farm.planting/${o.planting}`" class="link">{{ o.crop }}, {{ o.field }}</RouterLink></p><p class="text-quiet">{{ o.sownOn ? `Sown on ${formatDate(o.sownOn)}, harvested` : 'Harvested' }} on {{ formatDate(o.day) }}, <RouterLink :to="`/r/farm.harvest/${o.harvest}`" class="link">{{ o.number }}</RouterLink></p><TaskList :tasks="o.tasks" :can-work="false" /></section>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import WorkDialog from './WorkDialog.vue'
import type { Task } from './kit'
import { useSide } from './side'

/** Says that planned work is done, with the goods it really used. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const { data: t, refresh } = useSide<Task>('farm.task', props.record.id, `/api/farm/work/${props.record.id}`)
const doing = ref(false)
async function done() { doing.value = false; await refresh() }
</script>

<template>
  <section v-if="t && t.state === 'PLANNED' && can('farm.diary.write') && !record.archived" class="panel space-y-3 p-4 text-sm" aria-label="Done"><p>Goods leave the stock when you say that it is done.</p><UButton icon="i-lucide-check" @click="doing = true">It is done</UButton></section>
  <WorkDialog v-if="t && doing" :task="t" @close="doing = false" @done="done" />
</template>

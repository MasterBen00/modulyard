<script setup lang="ts">
import { formatDate, formatNumber } from '../../core/format'
import { ICONS, type Task } from './kit'

/** Lines of the work diary. What is still to do gets a button. */
defineProps<{ tasks: Task[]; canWork: boolean; places?: boolean }>()
const emit = defineEmits<{ done: [task: Task] }>()
</script>

<template>
  <ul class="divide-y divide-line">
    <li v-for="t in tasks" :key="t.id" class="flex items-start gap-3 py-2.5"><UIcon :name="ICONS[t.kind] ?? 'i-lucide-notebook-pen'" class="mt-0.5 size-4 shrink-0 text-quiet" />
      <span class="min-w-0 flex-1"><RouterLink :to="`/r/farm.task/${t.id}`" class="link break-words" :class="t.state === 'PLANNED' && 'font-medium'">{{ t.title }}</RouterLink><span v-if="places && t.place" class="block break-words">{{ t.place }}</span><span v-if="t.goods.length" class="block break-words text-quiet">{{ t.goods.map((g) => `${formatNumber(g.quantity)} ${g.unit} ${g.name}`).join(', ') }}</span><span v-if="t.result" class="block break-words text-quiet">{{ t.result }}</span>
        <span class="block" :class="t.late ? 'text-bad' : 'text-quiet'">{{ t.state === 'PLANNED' ? formatDate(t.dueOn) : t.state === 'DONE' && t.doneAt ? `Done on ${formatDate(t.doneAt.slice(0, 10))}` : 'Cancelled' }}{{ t.late ? ', late' : '' }}{{ t.person ? `, ${t.person}` : '' }}</span></span>
      <UButton v-if="canWork && t.state === 'PLANNED'" size="sm" color="neutral" variant="outline" :aria-label="`Done: ${t.title}`" @click="emit('done', t)">Done</UButton></li>
  </ul>
</template>

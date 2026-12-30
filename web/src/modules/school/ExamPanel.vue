<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'

const props = defineProps<{ type: RecordType; record: Rec }>()
const course = () => { const x = props.record.values.courseId; return x && typeof x === 'object' ? String((x as { id: string }).id) : String(x) }
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Marks"><h2 class="font-semibold">Marks</h2><p class="mt-1 text-quiet">{{ record.values.published ? 'Families see these marks.' : 'Only the school sees these marks until you publish them.' }}</p><UButton class="mt-3" size="sm" icon="i-lucide-pencil-line" :to="{ path: '/school/marks', query: { course: course(), term: 'all' } }">Enter marks</UButton></section>
</template>

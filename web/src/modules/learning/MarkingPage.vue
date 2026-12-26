<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { formatMoment } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'

interface Waiting { kind: 'ATTEMPT' | 'ASSIGNMENT'; id: string; learner: string; course: string; title: string; since: string }
const { data, error } = useQuery({ queryKey: ['learning-marking'], queryFn: () => get<Waiting[]>('/api/m/learning/marking') })
</script>

<template>
  <PageHeader title="Marking" note="What people handed in and nobody has marked yet. The oldest is first." />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-48 w-full rounded-xl" aria-label="Loading" />
  <UEmpty v-else-if="!data.length" icon="i-lucide-circle-check" title="Nothing to mark" description="Assignments and open quiz answers appear here." />
  <ul v-else class="panel max-w-3xl divide-y divide-line text-sm">
    <li v-for="w in data" :key="w.id" class="flex flex-wrap items-center justify-between gap-3 p-4"><div class="min-w-0 flex-1 basis-60"><p class="font-medium break-words">{{ w.learner }}</p><p class="break-words text-quiet">{{ w.kind === 'ATTEMPT' ? 'Quiz' : 'Assignment' }} “{{ w.title }}” in {{ w.course }}, {{ formatMoment(w.since) }}</p></div><UButton :to="`/learning/marking/${w.kind === 'ATTEMPT' ? 'attempt' : 'assignment'}/${w.id}`" color="neutral" variant="outline" :aria-label="`Mark ${w.title} of ${w.learner}`">Mark</UButton></li>
  </ul>
</template>

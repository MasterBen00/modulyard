<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoment } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import type { Said } from './types'

interface Waiting { id: string; course: string; courseName: string; lesson: string; who: string; text: string; at: string; answers: Said[] }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['learning-questions'], queryFn: () => get<Waiting[]>('/api/m/learning/talk') })
const texts = ref<Record<string, string>>({})
const busy = ref(false)
async function doing(id: string, what: string, done: string) {
  busy.value = true
  if (await attempt(() => post(`/api/m/learning/talk/${id}/${what}`, what === 'answer' ? { text: texts.value[id] ?? '' } : undefined), done)) await client.invalidateQueries({ queryKey: ['learning-questions'] })
  busy.value = false
}
</script>

<template>
  <PageHeader title="Learner questions" note="Questions under lessons that no trainer has answered yet. The oldest is first." />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-48 w-full rounded-xl" aria-label="Loading" />
  <UEmpty v-else-if="!data.length" icon="i-lucide-message-circle-question" title="No open questions" description="Switch questions on in a course, and what learners ask appears here." />
  <ul v-else class="max-w-3xl space-y-4">
    <li v-for="q in data" :key="q.id" class="panel space-y-3 p-4 text-sm" :aria-label="q.text">
      <p class="text-quiet"><RouterLink :to="`/r/learning.course/${q.course}`" class="link">{{ q.courseName }}</RouterLink>, {{ q.lesson }}. {{ q.who }}, {{ formatMoment(q.at) }}</p>
      <p class="font-medium whitespace-pre-line break-words">{{ q.text }}</p>
      <ul v-if="q.answers.length" class="space-y-2 border-l-2 border-line pl-3"><li v-for="a in q.answers" :key="a.id" class="flex justify-between gap-3"><span class="min-w-0 break-words"><span class="text-quiet">{{ a.who }}:</span> {{ a.text }}</span><button type="button" class="link shrink-0" :disabled="busy" @click="doing(a.id, 'hide', 'Hidden')">Hide</button></li></ul>
      <textarea v-model="texts[q.id]" class="input min-h-20" rows="3" maxlength="2000" :aria-label="`Answer to ${q.who}`" />
      <div class="flex flex-wrap gap-2"><UButton :disabled="busy" @click="doing(q.id, 'answer', 'Answered')">Answer</UButton><UButton color="neutral" variant="outline" :disabled="busy" @click="doing(q.id, 'settle', 'Done')">No answer needed</UButton><UButton color="neutral" variant="ghost" :disabled="busy" @click="doing(q.id, 'hide', 'Hidden')">Hide from learners</UButton></div>
    </li>
  </ul>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatMoment, formatNumber } from '../../core/format'
import { attempt } from '../../core/ui/toast'
import { count } from './text'
import type { LessonData } from './types'

const props = defineProps<{ quiz: NonNullable<LessonData['quiz']>; active: boolean; at: string; lesson: string }>()
const emit = defineEmits<{ open: [id: string]; changed: [] }>()
const open = computed(() => props.quiz.tries.find((t) => t.state === 'OPEN'))
const passed = computed(() => props.quiz.tries.some((t) => t.passed))
const waits = computed(() => props.quiz.tries.some((t) => t.state === 'WAITING'))
const busy = ref(false)
async function start() {
  busy.value = true
  await attempt(async () => {
    const made = await post<{ id: string }>(`${props.at}/lessons/${props.lesson}/attempts`)
    emit('changed')
    emit('open', made.id)
  })
  busy.value = false
}
</script>

<template>
  <section class="space-y-4" aria-label="Quiz">
    <ul class="space-y-1 text-sm">
      <li>{{ count(quiz.questions, 'question') }}. You need {{ formatNumber(quiz.pass) }}% to pass.</li>
      <li v-if="quiz.minutes">You have {{ count(quiz.minutes, 'minute') }}. The time goes on when you close the page, and your saved answers count when it ends.</li>
      <li v-if="quiz.attempts">{{ count(quiz.left ?? 0, 'attempt') }} left of {{ quiz.attempts }}.</li>
    </ul>
    <template v-if="active">
      <UButton v-if="open" @click="emit('open', open.id)">Go on with the quiz</UButton>
      <p v-else-if="waits" class="text-sm">A trainer looks at your answers. You get an email when they are marked.</p>
      <UButton v-else-if="!passed && quiz.left !== 0" :loading="busy" @click="start">{{ quiz.tries.length ? 'Try again' : 'Start the quiz' }}</UButton>
      <p v-else-if="!passed" class="text-sm text-bad">You have no attempts left. Ask your trainer for another one.</p>
    </template>
    <div v-if="quiz.tries.some((t) => t.state !== 'OPEN')">
      <h3 class="mb-2 text-sm font-semibold">Your attempts</h3>
      <ul class="divide-y divide-line rounded-lg border border-line text-sm">
        <li v-for="t in quiz.tries.filter((x) => x.state !== 'OPEN')" :key="t.id" class="flex flex-wrap items-center justify-between gap-x-4 gap-y-1 px-3 py-2.5"><span class="min-w-0"><span class="font-medium">Attempt {{ t.number }}</span><span class="text-quiet">, {{ formatMoment(t.submittedAt) }}</span></span><span class="flex items-center gap-3"><span v-if="t.state === 'WAITING'" class="text-quiet">Waits for marking</span><span v-else :class="t.passed ? 'text-success' : 'text-bad'">{{ formatNumber(t.score) }}%, {{ t.passed ? 'passed' : 'not passed' }}</span><button type="button" class="link" :aria-label="`Look at attempt ${t.number}`" @click="emit('open', t.id)">Look</button></span></li>
      </ul>
    </div>
  </section>
</template>

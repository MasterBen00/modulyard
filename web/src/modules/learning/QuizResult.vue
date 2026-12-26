<script setup lang="ts">
import { formatMoment, formatNumber } from '../../core/format'
import type { Answered, Result } from './types'

/** @slot mark something to add below a question, for the trainer */
defineProps<{ result: Result; trainer?: boolean }>()
const points = (q: Answered) => (q.points === null ? 'Waits for marking' : `${formatNumber(q.points)} of ${formatNumber(q.most)} ${Number(q.most) === 1 ? 'point' : 'points'}`)
</script>

<template>
  <div class="space-y-6">
    <header>
      <h2 class="text-xl font-semibold tracking-tight break-words">{{ result.quiz }}</h2>
      <p v-if="result.state === 'WAITING'" class="mt-1">{{ trainer ? 'Waits for your points.' : 'Submitted. A trainer looks at your answers, and you get an email when they are marked.' }}</p>
      <p v-else class="mt-1 flex items-start gap-2 font-medium"><UIcon :name="result.passed ? 'i-lucide-circle-check' : 'i-lucide-circle-x'" class="mt-0.5 size-5 shrink-0" :class="result.passed ? 'text-success' : 'text-bad'" />{{ result.passed ? 'Passed' : 'Not passed' }} with {{ formatNumber(result.score) }}%. {{ formatNumber(result.pass) }}% was needed.</p>
      <p class="mt-1 text-sm text-quiet">Attempt {{ result.number }}, submitted {{ formatMoment(result.submittedAt) }}<template v-if="result.points">, {{ formatNumber(result.points) }} of {{ formatNumber(result.most) }} points</template>.<template v-if="result.late"> The time was over, so the answers that were saved by then count.</template></p>
    </header>
    <ol v-if="result.questions.length" class="space-y-5">
      <li v-for="(q, i) in result.questions" :key="q.key" class="rounded-lg border border-line p-4">
        <p class="flex items-baseline justify-between gap-3 text-sm text-quiet"><span>Question {{ i + 1 }}</span><span class="shrink-0" :class="q.points !== null && (Number(q.points) === Number(q.most) ? 'text-success' : Number(q.points) === 0 && 'text-bad')">{{ points(q) }}</span></p>
        <p class="font-medium break-words">{{ q.text }}</p>
        <ul v-if="q.choices.length" class="mt-3 space-y-1.5 text-sm">
          <li v-for="c in q.choices" :key="c.key" class="flex items-start gap-2"><UIcon :name="q.mine?.choices?.includes(c.key) ? 'i-lucide-circle-dot' : 'i-lucide-circle'" class="mt-0.5 size-4 shrink-0 text-quiet" /><span class="min-w-0 break-words">{{ c.text }}<span v-if="q.mine?.choices?.includes(c.key)" class="text-quiet"> ({{ trainer ? 'their' : 'your' }} answer)</span><span v-if="q.right?.includes(c.key)" class="font-medium text-success"> (right)</span></span></li>
        </ul>
        <p v-else class="mt-3 text-sm whitespace-pre-wrap break-words"><span class="text-quiet">{{ trainer ? 'Their' : 'Your' }} answer: </span>{{ q.mine?.text ?? 'none' }}</p>
        <p v-if="q.accepted?.length" class="mt-2 text-sm break-words"><span class="text-quiet">Right: </span>{{ q.accepted.join(', ') }}</p>
        <p v-if="q.explanation" class="mt-2 text-sm whitespace-pre-wrap break-words text-quiet">{{ q.explanation }}</p>
        <p v-if="q.note" class="mt-2 text-sm whitespace-pre-wrap break-words"><span class="text-quiet">From the trainer: </span>{{ q.note }}</p>
        <slot name="mark" :question="q" :number="i + 1" />
      </li>
    </ol>
  </div>
</template>

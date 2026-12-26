<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import CopyAddress from './CopyAddress.vue'

interface Result { question: string; kind: string; answers: number; average: string | null; score: number | null; counts: { answer: string; number: number }[]; texts: string[] }
const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: computed(() => ['marketing-survey', props.record.id, props.record.version]), queryFn: () => get<{ address: string; open: boolean; replies: number; questions: Result[] }>(`/api/m/marketing/surveys/${props.record.id}/results`) })
const share = (r: Result, n: number) => (r.answers ? Math.round((100 * n) / r.answers) : 0)
</script>

<template>
  <section v-if="data" class="panel space-y-4 p-4 text-sm" aria-label="Answers">
    <h2 class="font-semibold">{{ formatNumber(data.replies) }} {{ data.replies === 1 ? 'person' : 'people' }} answered</h2>
    <CopyAddress v-if="data.open" :address="data.address" label="Address of the survey" />
    <p v-else class="text-quiet">The page is closed. Tick "Open for answers" and save to open it.</p>
    <div v-for="(q, i) in data.questions" :key="i" class="border-t border-line pt-3">
      <h3 class="font-medium break-words">{{ q.question }}</h3>
      <p v-if="q.score !== null" class="mt-1"><span class="text-xl font-semibold">{{ q.score > 0 ? '+' : '' }}{{ q.score }}</span> <span class="text-quiet">customer score, from -100 to 100</span></p>
      <p v-if="q.average !== null" class="text-quiet">Average {{ q.average }}</p>
      <p v-if="!q.answers" class="mt-1 text-quiet">No answers yet</p>
      <ul v-else-if="q.counts.length" class="mt-2 space-y-1"><li v-for="c in q.counts" :key="c.answer" class="grid grid-cols-[minmax(1.5rem,auto)_1fr_auto] items-center gap-2"><span class="max-w-32 truncate" :title="c.answer">{{ c.answer }}</span><span class="h-2 overflow-hidden rounded-full bg-raised"><span class="block h-full rounded-full bg-primary" :style="{ width: `${share(q, c.number)}%` }" /></span><span class="text-quiet tabular-nums">{{ c.number }}</span></li></ul>
      <ul v-if="q.texts.length" class="mt-2 max-h-64 space-y-2 overflow-y-auto"><li v-for="(t, n) in q.texts" :key="n" class="rounded-md bg-raised p-2 whitespace-pre-wrap break-words">{{ t }}</li></ul>
    </div>
    <p class="border-t border-line pt-3 text-quiet">Who answered is not kept.</p>
  </section>
</template>

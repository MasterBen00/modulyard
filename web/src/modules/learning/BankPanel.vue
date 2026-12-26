<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatNumber } from '../../core/format'
import { listWith } from '../../core/records/address'
import { records } from '../../core/records/client'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import DraftQuestions from './DraftQuestions.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: ['list', 'learning.question', 'bank', props.record.id], queryFn: () => records('learning.question').find({ filters: [{ field: 'bankId', operator: 'is', value: props.record.id }], size: 100 }), enabled: can('learning.question.view') })
const add = computed(() => newWith('learning.question', { bankId: props.record.id }, { bankId: props.record.values.name as string }))
const drafting = ref(false)
const helper = useQuery({ queryKey: ['learning', 'question-drafts'], queryFn: () => get<{ ready: boolean }>('/api/m/learning/question-drafts'), enabled: can('learning.question.create') })
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Questions">
    <div class="flex items-baseline justify-between gap-3"><h2 class="font-semibold">Questions</h2><RouterLink v-if="data?.total" :to="listWith('learning.question', [{ field: 'bankId', operator: 'is', value: record.id }])" class="link">All {{ data.total }}</RouterLink></div>
    <ul v-if="data?.rows.length" class="divide-y divide-line"><li v-for="q in data.rows" :key="q.id" class="flex justify-between gap-3 py-2"><RouterLink :to="`/r/learning.question/${q.id}`" class="min-w-0 break-words hover:underline">{{ q.values.name }}</RouterLink><span class="shrink-0 text-quiet">{{ formatNumber(q.values.points as string) }} {{ Number(q.values.points) === 1 ? 'point' : 'points' }}</span></li></ul>
    <p v-else-if="data" class="text-quiet">No questions yet.</p>
    <UButton v-if="can('learning.question.create') && !record.archived" color="neutral" variant="outline" icon="i-lucide-plus" :to="add">Add a question</UButton>
    <UButton v-if="helper.data.value?.ready && can('learning.question.create') && !record.archived" color="neutral" variant="outline" icon="i-lucide-sparkles" @click="drafting = true">Draft from a course</UButton>
    <DraftQuestions v-if="drafting" :bank="record.id" @close="drafting = false" />
    <p class="text-quiet">Published courses keep the questions of their day. Publish a course again to use new ones.</p>
  </section>
</template>

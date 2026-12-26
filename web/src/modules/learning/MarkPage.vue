<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatNumber } from '../../core/format'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import LessonBlocks from './LessonBlocks.vue'
import QuizResult from './QuizResult.vue'
import type { Block, Result, Work } from './types'
import WorkList from './WorkList.vue'

const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const quiz = route.params.kind === 'attempt'
const id = route.params.id as string
const at = `/api/m/learning/${quiz ? 'attempts' : 'assignments'}/${id}`
const { data, error } = useQuery({ queryKey: ['learning-mark', id], queryFn: () => get<{ learner: string; courseName: string; result?: Result; blocks?: Block[]; works?: Work[] }>(at), refetchOnWindowFocus: false })
const work = computed(() => data.value?.works?.find((w) => w.id === id))
const waits = computed(() => (data.value?.result ?? work.value)?.state === 'WAITING' && can(quiz ? 'learning.attempt.edit' : 'learning.assignment.edit'))
const marks = ref<Record<string, { points: string; note: string }>>({})
const mark = (key: string) => (marks.value[key] ??= { points: '', note: '' })
const points = ref('')
const feedback = ref('')
const form = useForm()
async function save() {
  const body = quiz ? { marks: Object.fromEntries(Object.entries(marks.value).map(([k, m]) => [k, { points: m.points.trim() || null, note: m.note }])) } : { points: points.value.trim() || null, feedback: feedback.value }
  if (!(await form.submit(() => post(`${at}/mark`, body)))) return
  toast('Marked. The learner gets an email.')
  await Promise.all(['learning-mark', 'learning-marking', 'learning-enrolment', 'record', 'list'].map((k) => client.invalidateQueries({ queryKey: [k] })))
  await router.push('/learning/marking')
}
</script>

<template>
  <PageHeader :title="data?.learner ?? 'Marking'" :note="data?.courseName" :back="{ to: '/learning/marking', title: 'Marking' }" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-80 w-full max-w-3xl rounded-xl" aria-label="Loading" />
  <form v-else class="max-w-3xl space-y-6" novalidate @submit.prevent="save">
    <div class="panel space-y-6 p-5 sm:p-7">
      <QuizResult v-if="data.result" :result="data.result" trainer>
        <template #mark="{ question: q, number }">
          <div v-if="waits && q.points === null" class="mt-4 grid gap-4 border-t border-line pt-4 sm:grid-cols-[8rem_minmax(0,1fr)]">
            <FormField v-slot="x" :label="`Points of ${formatNumber(q.most)}`" :error="form.fields.value[q.key]"><input :id="x.id" v-model="mark(q.key).points" inputmode="decimal" class="input" :aria-label="`Points for question ${number}`" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
            <FormField v-slot="x" label="What you want to say"><textarea :id="x.id" v-model="mark(q.key).note" class="input min-h-16" maxlength="5000" /></FormField>
          </div>
        </template>
      </QuizResult>
      <template v-else-if="work">
        <h2 class="text-xl font-semibold tracking-tight break-words">{{ work.task }}</h2>
        <details v-if="data.blocks?.length" class="text-sm"><summary class="cursor-pointer font-medium">What was asked</summary><LessonBlocks class="mt-3" :blocks="data.blocks" at="/api/m/learning/files/" /></details>
        <WorkList :works="data.works!" at="/api/m/learning/files/" />
        <div v-if="waits" class="space-y-4 border-t border-line pt-5">
          <FormField v-slot="x" :label="`Points of ${formatNumber(work.most)}`" required :error="form.fields.value.points" :help="`${formatNumber(work.pass)} are needed to pass.`"><input :id="x.id" v-model="points" inputmode="decimal" class="input max-w-32" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
          <FormField v-slot="x" label="Feedback" :error="form.fields.value.feedback" help="The learner reads this."><textarea :id="x.id" v-model="feedback" class="input min-h-28" maxlength="20000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        </div>
      </template>
    </div>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton v-if="waits" type="submit" :loading="form.busy.value">Save and tell the learner</UButton>
  </form>
</template>

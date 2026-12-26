<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { useRefresh } from './hr'

/** Surveys the person can still answer. */
interface Survey { id: string; name: string; note: string | null; closesOn: string; least: number; questions: { id: string; text: string; score: boolean }[] }
const { data } = useQuery({ queryKey: ['hr', 'surveys'], queryFn: () => get<Survey[]>('/api/hr/surveys') })
const refresh = useRefresh()
const form = useForm()
const now = ref<Survey | null>(null)
const scores = ref<Record<string, number>>({})
const texts = ref<Record<string, string>>({})
function begin(s: Survey) { scores.value = {}; texts.value = {}; now.value = s }
async function send() {
  const s = now.value!
  if (!(await form.submit(() => post(`/api/hr/surveys/${s.id}`, { answers: s.questions.map((q) => (q.score ? { question: q.id, score: scores.value[q.id] ?? null } : { question: q.id, text: texts.value[q.id] ?? null })) })))) return
  toast('Thank you. Nobody can see that these answers are yours.')
  now.value = null
  await refresh()
}
</script>

<template>
  <section v-if="data?.length" class="panel" aria-label="Surveys">
    <h2 class="border-b border-line px-5 py-3 text-base font-semibold">Surveys</h2>
    <ul class="divide-y divide-line text-sm"><li v-for="s in data" :key="s.id" class="flex flex-wrap items-center justify-between gap-3 px-5 py-3"><span class="min-w-0"><span class="block font-medium">{{ s.name }}</span><span class="block text-quiet">Until {{ formatDate(s.closesOn) }}, without your name</span></span><UButton size="sm" @click="begin(s)">Answer</UButton></li></ul>
    <ModalDialog v-if="now" :title="now.name" wide @close="now = null">
      <form class="space-y-5 text-sm" novalidate @submit.prevent="send">
        <p v-if="now.note" class="break-words whitespace-pre-line">{{ now.note }}</p>
        <p class="text-quiet">We keep that you answered, but not which answers are yours. Results are shown after the last day, and only when at least {{ now.least }} people answered. Do not write names in your own words if you want to stay unknown.</p>
        <template v-for="q in now.questions" :key="q.id">
          <fieldset v-if="q.score"><legend class="font-medium">{{ q.text }}</legend>
            <div class="mt-2 flex flex-wrap items-center gap-4"><span class="text-quiet">Not at all</span><label v-for="n in 5" :key="n" class="flex items-center gap-1.5"><input v-model="scores[q.id]" type="radio" :name="q.id" :value="n" />{{ n }}</label><span class="text-quiet">Very much</span></div>
          </fieldset>
          <FormField v-else v-slot="x" :label="q.text"><textarea :id="x.id" v-model="texts[q.id]" class="input min-h-20" rows="3" /></FormField>
        </template>
        <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Send</UButton>
      </form>
    </ModalDialog>
  </section>
</template>

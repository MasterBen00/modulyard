<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate } from '../../core/format'
import { useForm } from '../../core/ui/form'
import FormField from '../../core/ui/FormField.vue'
import { attempt } from '../../core/ui/toast'
import OpenFrame from './OpenFrame.vue'

interface Answer { id: string; name: string; text: string; fromUs: boolean; best: boolean; at: string }
const route = useRoute()
const { company, id } = route.params as { company: string; id: string }
const base = `/api/open/helpdesk/${encodeURIComponent(company)}/questions/${encodeURIComponent(id)}`
const { data, error, refetch } = useQuery({ queryKey: ['help', company, 'question', id], queryFn: () => get<{ company: string; title: string; text: string | null; topic: string | null; name: string; at: string; same: number; closed: boolean; answers: Answer[] }>(base), retry: false })
watch(data, (d) => { if (d) document.title = `${d.title}, ${d.company}` }, { immediate: true })

const SAME = `same-question-${id}`
const said = ref(!!localStorage.getItem(SAME))
async function same() {
  if (!(await attempt(() => post(`${base}/same`)))) return
  said.value = true
  localStorage.setItem(SAME, '1')
  await refetch()
}
const stop = ref(typeof route.query.stop === 'string' ? route.query.stop : '')
const stopped = ref(false)
async function noMore() { if (await attempt(() => post(`${base}/stop`, { key: stop.value }))) stopped.value = true }

const empty = () => ({ text: '', name: '', website: '' })
const mine = ref(empty())
const sent = ref(false)
const form = useForm()
async function send() {
  if (!(await form.submit(() => post(`${base}/answers`, mine.value)))) return
  sent.value = true
  mine.value = empty()
}
</script>

<template>
  <OpenFrame :company="data?.company" :title="data?.title" :home="`/help/${company}/questions`" :error :ready="!!data">
    <div v-if="stop" class="panel mb-5 flex flex-wrap items-center justify-between gap-3 p-4 text-sm"><p v-if="stopped" role="status">You get no more emails about this question.</p><template v-else><p>Do you want no more emails about this question?</p><UButton color="neutral" variant="outline" @click="noMore">No more emails</UButton></template></div>
    <template v-if="data">
      <article class="panel p-5 sm:p-6"><p v-if="data.text" class="mb-4 leading-relaxed break-words whitespace-pre-wrap">{{ data.text }}</p><div class="flex flex-wrap items-center justify-between gap-3 text-sm text-quiet"><span>{{ data.name }}, {{ formatDate(data.at) }}</span><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-hand" :disabled="said" @click="same">I have this too{{ data.same ? ` (${data.same})` : '' }}</UButton></div></article>
      <h2 class="mt-8 mb-3 font-semibold">{{ data.answers.length ? `${data.answers.length} ${data.answers.length === 1 ? 'answer' : 'answers'}` : 'No answers yet' }}</h2>
      <ol class="space-y-3"><li v-for="a in data.answers" :key="a.id" class="panel p-5" :class="{ 'border-success': a.best }">
        <p v-if="a.best" class="mb-2 flex items-center gap-1.5 text-sm font-medium text-success"><UIcon name="i-lucide-circle-check" class="size-4" />Best answer</p><p class="leading-relaxed break-words whitespace-pre-wrap">{{ a.text }}</p><p class="mt-3 text-sm text-quiet">{{ a.name }}<span v-if="a.fromUs" class="ml-1.5 rounded-full border border-line px-2 py-0.5 text-xs font-medium text-brand">{{ data.company }}</span><span v-else>,</span> {{ formatDate(a.at) }}</p></li></ol>
      <p v-if="sent" role="status" class="panel mt-6 p-5 text-sm">Thank you. We read every answer first, so it can take a while before yours is shown here.</p>
      <p v-else-if="data.closed" class="mt-6 text-sm text-quiet">This question takes no more answers.</p>
      <form v-else class="panel mt-6 space-y-4 p-5 sm:p-6" novalidate @submit.prevent="send">
        <h2 class="font-semibold">Do you know the answer?</h2>
        <FormField v-slot="x" label="Your answer" required :error="form.fields.value.text" help="Everybody can read this."><textarea :id="x.id" v-model="mine.text" class="input min-h-28" maxlength="5000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <FormField v-slot="x" label="Your name" required :error="form.fields.value.name" help="Everybody can see it."><input :id="x.id" v-model="mine.name" class="input" maxlength="60" autocomplete="given-name" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <div class="hidden" aria-hidden="true"><label>Leave this empty<input v-model="mine.website" name="website" tabindex="-1" autocomplete="off" /></label></div>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" icon="i-lucide-send" :disabled="form.busy.value">Send</UButton>
      </form>
    </template>
  </OpenFrame>
</template>

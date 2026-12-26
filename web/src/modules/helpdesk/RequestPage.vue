<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoment } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import OpenFrame from './OpenFrame.vue'

/** One request as its customer sees it, opened with the secret address from an email. */
interface View {
  company: string; number: string; subject: string; state: string; helpPage: string | null
  messages: { customer: boolean; automatic: boolean; name: string | null; text: string; at: string }[]
  survey: { score: number | null } | null
}
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const base = computed(() => `/api/open/helpdesk/t/${encodeURIComponent(route.params.token as string)}`)
const { data, error } = useQuery({ queryKey: computed(() => ['request', base.value]), queryFn: () => get<View>(base.value), retry: false, refetchInterval: 60_000 })
watch(data, (d) => { if (d) document.title = `${d.subject}, ${d.company}` }, { immediate: true })
const refresh = () => client.invalidateQueries({ queryKey: ['request', base.value] })
const states: Record<string, string> = { NEW: 'We have it', OPEN: 'We are working on it', WAITING: 'Waiting for your answer', SOLVED: 'Solved', CLOSED: 'Closed' }
const done = computed(() => ['SOLVED', 'CLOSED'].includes(data.value?.state ?? ''))

const text = ref('')
const reply = useForm()
async function send() {
  if (!(await reply.submit(() => post(`${base.value}/reply`, { text: text.value })))) return
  text.value = ''
  toast('Sent')
  await refresh()
}
async function solved() { if (await attempt(() => post(`${base.value}/solved`), 'Good to hear')) await refresh() }

const scores = ['Very bad', 'Bad', 'Fine', 'Good', 'Very good']
const score = ref<number>()
const comment = ref('')
const survey = useForm()
async function rate() {
  if (await survey.submit(() => post(`${base.value}/survey`, { score: score.value, comment: comment.value }))) await refresh()
}

const asking = ref(false)
const next = ref({ subject: '', text: '' })
const another = useForm()
async function ask() {
  let token = ''
  if (!(await another.submit(async () => { token = (await post<{ token: string }>(`${base.value}/new`, next.value)).token }))) return
  asking.value = false
  next.value = { subject: '', text: '' }
  toast('Sent. This is your new request.')
  await router.push(`/help/t/${token}`)
  scrollTo(0, 0)
}
</script>

<template>
  <OpenFrame :company="data?.company" :title="data?.subject" :error :ready="!!data">
    <template #below><p class="mt-1 flex flex-wrap items-center gap-2 text-sm text-quiet"><UBadge :color="data?.state === 'SOLVED' ? 'success' : data?.state === 'WAITING' ? 'warning' : done ? 'neutral' : 'primary'" variant="subtle" class="rounded-full">{{ states[data?.state ?? ''] }}</UBadge>{{ data?.number }}</p></template>
    <div v-if="data" class="space-y-6">
      <form v-if="data.survey && data.survey.score === null" class="panel space-y-4 p-5" novalidate @submit.prevent="rate">
        <fieldset>
          <legend class="mb-3 font-semibold">How did we do?</legend>
          <div class="grid grid-cols-5 gap-2">
            <label v-for="(s, i) in scores" :key="s" class="flex cursor-pointer flex-col items-center gap-1 rounded-lg border border-line px-1 py-3 text-center text-xs hover:border-edge has-checked:border-brand has-checked:text-brand has-focus-visible:outline-2 has-focus-visible:outline-brand"><input v-model="score" type="radio" name="score" :value="i + 1" class="sr-only" /><span class="text-lg font-semibold" aria-hidden="true">{{ i + 1 }}</span>{{ s }}</label>
          </div>
        </fieldset>
        <FormField v-slot="x" label="Anything to add?" :error="survey.fields.value.comment"><textarea :id="x.id" v-model="comment" class="input min-h-16" maxlength="2000" :aria-describedby="x.describedby" /></FormField>
        <p v-if="survey.problem.value" role="alert" class="text-sm text-bad">{{ survey.problem.value }}</p>
        <UButton type="submit" :disabled="!score || survey.busy.value">Send</UButton>
      </form>
      <p v-else-if="data.survey" role="status" class="panel p-4 text-sm">Thank you for telling us how we did.</p>

      <ul class="space-y-3" aria-label="Messages">
        <li v-for="(m, i) in data.messages" :key="i" class="rounded-xl border border-line p-4 text-sm shadow-xs" :class="m.customer ? 'bg-raised/60 sm:ml-8' : 'bg-panel sm:mr-8'">
          <p class="mb-1.5 text-quiet"><span class="font-medium break-words text-ink">{{ m.customer ? (m.name ?? 'You') : m.automatic ? data.company : (m.name ?? data.company) }}</span> {{ formatMoment(m.at) }}</p>
          <p class="whitespace-pre-wrap break-words">{{ m.text }}</p>
        </li>
      </ul>

      <form class="panel space-y-3 p-5" novalidate @submit.prevent="send">
        <FormField v-slot="x" :label="done ? 'Not solved? Write to us and we will open it again' : 'Your message'" :error="reply.fields.value.text"><textarea :id="x.id" v-model="text" class="input min-h-28" maxlength="20000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <p v-if="reply.problem.value && !reply.fields.value.text" role="alert" class="text-sm text-bad">{{ reply.problem.value }}</p>
        <div class="flex flex-wrap gap-2"><UButton type="submit" icon="i-lucide-send" :disabled="reply.busy.value || !text.trim()">Send</UButton><UButton v-if="!done" color="neutral" variant="outline" icon="i-lucide-check" @click="solved">It is solved</UButton></div>
      </form>

      <div class="text-sm">
        <form v-if="asking" class="panel space-y-3 p-5" novalidate @submit.prevent="ask">
          <h2 class="font-semibold">Ask something new</h2>
          <FormField v-slot="x" label="In a few words" required :error="another.fields.value.subject"><input :id="x.id" v-model="next.subject" class="input" maxlength="300" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
          <FormField v-slot="x" label="Tell us more" required :error="another.fields.value.text"><textarea :id="x.id" v-model="next.text" class="input min-h-28" maxlength="20000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
          <p v-if="another.problem.value && !Object.keys(another.fields.value).length" role="alert" class="text-bad">{{ another.problem.value }}</p>
          <UButton type="submit" :disabled="another.busy.value">Send new request</UButton>
        </form>
        <p v-else class="flex flex-wrap gap-x-4 gap-y-2"><button type="button" class="link" @click="asking = true">Ask something new</button><a v-if="data.helpPage" :href="data.helpPage" class="link">Help page</a></p>
      </div>
    </div>
  </OpenFrame>
</template>

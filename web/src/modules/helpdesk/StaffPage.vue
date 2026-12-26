<script setup lang="ts">
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post } from '../../core/api'
import { formatMoment } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { toast } from '../../core/ui/toast'
import { useForm } from '../../core/ui/form'

interface Desk { queues: { id: string; name: string }[]; requests: { number: string; subject: string; state: string; asked: string; token: string }[]; articles: boolean }
const base = '/api/m/helpdesk/staff'
const queries = useQueryClient()
const { data, error } = useQuery({ queryKey: ['helpdesk', 'staff'], queryFn: () => get<Desk>(base) })
const states: Record<string, string> = { NEW: 'New', OPEN: 'We are on it', WAITING: 'Waiting for you', SOLVED: 'Solved', CLOSED: 'Closed', MERGED: 'Joined with another one' }

const typed = ref('')
const search = ref('')
let timer = 0
watch(typed, () => { clearTimeout(timer); timer = window.setTimeout(() => (search.value = typed.value.trim()), 300) })
const articles = useQuery({ queryKey: computed(() => ['helpdesk', 'staff', 'articles', search.value]), queryFn: () => get<{ id: string; title: string; topic: string | null; body: string }[]>(`${base}/articles?search=${encodeURIComponent(search.value)}`), enabled: computed(() => !!data.value?.articles), placeholderData: keepPreviousData })

const empty = () => ({ queueId: '', subject: '', text: '' })
const ask = ref(empty())
watch(data, (d) => { if (d?.queues.length === 1 && !ask.value.queueId) ask.value.queueId = d.queues[0]!.id }, { immediate: true })
const { busy, problem, fields, submit } = useForm()
async function send() {
  if (!(await submit(() => post(base, { ...ask.value, queueId: ask.value.queueId || null })))) return
  toast('Sent. You get an email when somebody answers.')
  ask.value = { ...empty(), queueId: data.value?.queues.length === 1 ? data.value.queues[0]!.id : '' }
  await queries.invalidateQueries({ queryKey: ['helpdesk', 'staff'] })
}
</script>

<template>
  <PageHeader title="Ask our team" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <div v-else-if="data" class="grid items-start gap-5 lg:grid-cols-2">
    <section class="panel p-5" aria-label="New request">
      <h2 class="font-semibold">What do you need?</h2>
      <p v-if="!data.queues.length" class="mt-2 text-sm text-quiet">No team answers colleagues here yet. Whoever looks after the help desk can open a queue and tick "Colleagues can ask here".</p>
      <form v-else class="mt-4 space-y-4" novalidate @submit.prevent="send">
        <FormField v-if="data.queues.length > 1" v-slot="x" label="Who should help?" required :error="fields.queueId"><select :id="x.id" v-model="ask.queueId" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby"><option value="" disabled>Choose</option><option v-for="q in data.queues" :key="q.id" :value="q.id">{{ q.name }}</option></select></FormField>
        <TextField v-model="ask.subject" label="In a few words" required maxlength="300" :error="fields.subject" />
        <FormField v-slot="x" label="Tell us more" required :error="fields.text"><textarea :id="x.id" v-model="ask.text" class="input min-h-32" maxlength="20000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
        <UButton type="submit" icon="i-lucide-send" :loading="busy">Send</UButton>
      </form>
    </section>
    <div class="space-y-5">
      <section class="panel overflow-hidden" aria-label="My requests">
        <h2 class="p-5 pb-3 font-semibold">My requests</h2>
        <p v-if="!data.requests.length" class="px-5 pb-5 text-sm text-quiet">You have not asked anything yet.</p>
        <ul v-else class="divide-y divide-line border-t border-line text-sm">
          <li v-for="r in data.requests" :key="r.number"><a :href="`/help/t/${r.token}`" target="_blank" rel="noopener" class="flex items-start gap-3 px-5 py-3 hover:bg-raised"><span class="min-w-0 flex-1"><span class="block font-medium break-words">{{ r.subject }}</span><span class="text-quiet">{{ r.number }}, {{ formatMoment(r.asked) }}</span></span><UBadge color="neutral" variant="subtle" :label="states[r.state]" /></a></li>
        </ul>
      </section>
      <section v-if="data.articles" class="panel p-5" aria-label="Help articles">
        <h2 class="font-semibold">Maybe it is written down</h2>
        <input v-model="typed" type="search" class="input mt-3" aria-label="Search the articles" placeholder="Search" />
        <p v-if="articles.data.value && !articles.data.value.length" role="status" class="mt-3 text-sm text-quiet">Nothing found. Try other words.</p>
        <details v-for="a in articles.data.value" :key="a.id" class="mt-3 border-t border-line pt-3 text-sm"><summary class="cursor-pointer font-medium">{{ a.title }}</summary><p class="mt-2 whitespace-pre-line break-words">{{ a.body }}</p></details>
      </section>
    </div>
  </div>
</template>

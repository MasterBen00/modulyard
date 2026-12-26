<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { useForm } from '../../core/ui/form'
import FormField from '../../core/ui/FormField.vue'
import OpenFrame from './OpenFrame.vue'

interface Question { id: string; title: string; topic: string | null; answers: number; solved: boolean; same: number }
const company = useRoute().params.company as string
const base = `/api/open/helpdesk/${encodeURIComponent(company)}/questions`
const typed = ref('')
const asking = ref(false)
const empty = () => ({ title: '', text: '', name: '', email: '', website: '' })
const ask = ref(empty())
const sent = ref(false)
// While somebody asks, the list shows what others asked already.
const search = ref('')
let timer = 0
watch(() => (asking.value ? ask.value.title : typed.value), (text) => { clearTimeout(timer); timer = window.setTimeout(() => (search.value = text.trim()), 350) })
const { data, error } = useQuery({ queryKey: computed(() => ['help', company, 'questions', search.value]), queryFn: () => get<{ company: string; questions: Question[] }>(`${base}?search=${encodeURIComponent(search.value)}`), placeholderData: keepPreviousData, retry: false })
watch(data, (d) => { if (d) document.title = `Questions, ${d.company}` }, { immediate: true })
const shown = computed(() => (asking.value ? (search.value ? data.value?.questions.slice(0, 5) : []) : data.value?.questions) ?? [])
const form = useForm()
async function send() {
  if (!(await form.submit(() => post(base, ask.value)))) return
  sent.value = true
  asking.value = false
  ask.value = empty()
}
</script>

<template>
  <OpenFrame :company="data?.company" title="Questions from customers" :home="`/help/${company}`" :error :ready="!!data">
    <p v-if="sent" role="status" class="panel mb-5 p-5 text-sm">Thank you. We read every question first, so it can take a while before yours is shown here.</p>
    <form v-if="asking" class="panel mb-5 grid gap-4 p-5 sm:grid-cols-2 sm:p-6" novalidate @submit.prevent="send">
      <h2 class="font-semibold sm:col-span-2">Ask a question</h2>
      <FormField v-slot="x" class="sm:col-span-2" label="Your question" required :error="form.fields.value.title"><input :id="x.id" v-model="ask.title" class="input" maxlength="200" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <div v-if="shown.length" class="text-sm sm:col-span-2" role="status"><p class="mb-1 font-medium">Is it one of these?</p><ul class="space-y-1"><li v-for="q in shown" :key="q.id"><RouterLink :to="`/help/${company}/questions/${q.id}`" class="link">{{ q.title }}</RouterLink></li></ul></div>
      <FormField v-slot="x" class="sm:col-span-2" label="Tell more" :error="form.fields.value.text" help="Everybody can read this. Leave out order numbers, addresses and other private things."><textarea :id="x.id" v-model="ask.text" class="input min-h-28" maxlength="5000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <FormField v-slot="x" label="Your name" required :error="form.fields.value.name" help="Everybody can see it."><input :id="x.id" v-model="ask.name" class="input" maxlength="60" autocomplete="given-name" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <FormField v-slot="x" label="Email" :error="form.fields.value.email" help="Never shown. Only to tell you about answers."><input :id="x.id" v-model="ask.email" type="email" class="input" maxlength="254" autocomplete="email" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <div class="hidden" aria-hidden="true"><label>Leave this empty<input v-model="ask.website" name="website" tabindex="-1" autocomplete="off" /></label></div>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad sm:col-span-2">{{ form.problem.value }}</p>
      <div class="flex gap-2 sm:col-span-2"><UButton type="submit" icon="i-lucide-send" :disabled="form.busy.value">Send</UButton><UButton color="neutral" variant="ghost" @click="asking = false">Cancel</UButton></div>
    </form>
    <template v-else>
      <div class="mb-4 flex flex-wrap gap-2"><input v-model="typed" type="search" class="input min-h-11 min-w-0 flex-1 basis-56" aria-label="Search the questions" placeholder="Search the questions" maxlength="200" /><UButton class="min-h-11" icon="i-lucide-plus" @click="asking = true; sent = false">Ask a question</UButton></div>
      <ul v-if="shown.length" class="panel divide-y divide-line">
        <li v-for="q in shown" :key="q.id"><RouterLink :to="`/help/${company}/questions/${q.id}`" class="flex items-start gap-3 px-4 py-3 hover:bg-raised"><span class="min-w-0 flex-1"><span class="block font-medium break-words">{{ q.title }}</span><span v-if="q.topic" class="text-sm text-quiet">{{ q.topic }}</span></span><span class="flex shrink-0 items-center gap-1 text-sm text-quiet"><UIcon v-if="q.solved" name="i-lucide-circle-check" class="size-4 text-success" aria-label="Solved" />{{ q.answers }} {{ q.answers === 1 ? 'answer' : 'answers' }}</span></RouterLink></li>
      </ul>
      <p v-else role="status" class="text-sm text-quiet">{{ search ? 'Nothing found. Try other words, or ask it.' : 'Nobody has asked anything yet.' }}</p>
    </template>
  </OpenFrame>
</template>

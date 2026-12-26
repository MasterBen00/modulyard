<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import OpenFrame from './OpenFrame.vue'

const company = useRoute().params.company as string
const base = `/api/open/helpdesk/${encodeURIComponent(company)}`
const { data, error } = useQuery({ queryKey: ['help', company], queryFn: () => get<{ company: string; form: boolean; articles: boolean; chat: boolean; questions: boolean; queues: { id: string; name: string }[] }>(base), retry: false })
watch(data, (d) => { if (d) document.title = `Help, ${d.company}` }, { immediate: true })

const typed = ref('')
const search = ref('')
let timer = 0
watch(typed, () => { clearTimeout(timer); timer = window.setTimeout(() => (search.value = typed.value.trim()), 300) })
const articles = useQuery({ queryKey: computed(() => ['help', company, 'articles', search.value]), queryFn: () => get<{ id: string; title: string; topic: string | null; start: string }[]>(`${base}/articles?search=${encodeURIComponent(search.value)}`), enabled: computed(() => !!data.value?.articles), placeholderData: keepPreviousData })

const empty = () => ({ name: '', email: '', subject: '', text: '', queueId: null as string | null, website: '' })
const ask = ref(empty())
const sentTo = ref('')
const form = useForm()
async function send() {
  if (!(await form.submit(() => post(`${base}/tickets`, ask.value)))) return
  sentTo.value = ask.value.email
  ask.value = empty()
}
</script>

<template>
  <OpenFrame :company="data?.company" title="How can we help?" :error :ready="!!data">
    <section v-if="data?.articles" class="mb-8" aria-label="Help articles">
      <div class="relative"><UIcon name="i-lucide-search" class="absolute top-3.5 left-3.5 size-4 text-quiet" /><input v-model="typed" type="search" class="input min-h-11 pl-10" aria-label="Search the help articles" placeholder="Search the help articles" maxlength="200" /></div>
      <ul v-if="articles.data.value?.length" class="panel mt-3 divide-y divide-line">
        <li v-for="a in articles.data.value" :key="a.id"><RouterLink :to="`/help/${company}/${a.id}`" class="block px-4 py-3 hover:bg-raised"><span class="block font-medium">{{ a.title }}</span><span class="line-clamp-1 text-sm text-quiet"><template v-if="a.topic">{{ a.topic }}: </template>{{ a.start }}</span></RouterLink></li>
      </ul>
      <p v-else-if="articles.data.value" role="status" class="mt-3 text-sm text-quiet">{{ search ? 'Nothing found. Try other words' : 'There are no articles yet' }}{{ data.form ? ', or ask us below.' : '.' }}</p>
    </section>
    <p v-if="data?.chat || data?.questions" class="mb-8 flex flex-wrap gap-2"><UButton v-if="data.chat" color="neutral" variant="outline" icon="i-lucide-messages-square" :to="`/help/chat/${company}`">Chat with us</UButton><UButton v-if="data.questions" color="neutral" variant="outline" icon="i-lucide-message-circle-question-mark" :to="`/help/${company}/questions`">Questions from customers</UButton></p>
    <section v-if="data?.form" class="panel p-5 sm:p-6" aria-label="Ask us">
      <div v-if="sentTo" role="status" class="text-sm">
        <h2 class="mb-1 text-lg font-semibold">Thank you, we have it</h2>
        <p>We will answer to <span class="font-medium break-all">{{ sentTo }}</span>.</p>
        <UButton class="mt-4" color="neutral" variant="outline" @click="sentTo = ''">Ask something else</UButton>
      </div>
      <form v-else class="grid gap-4 sm:grid-cols-2" novalidate @submit.prevent="send">
        <h2 class="font-semibold sm:col-span-2">Ask us</h2>
        <FormField v-slot="x" label="Your name" required :error="form.fields.value.name"><input :id="x.id" v-model="ask.name" class="input" autocomplete="name" maxlength="100" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <FormField v-slot="x" label="Email" required :error="form.fields.value.email"><input :id="x.id" v-model="ask.email" type="email" class="input" autocomplete="email" maxlength="254" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <FormField v-if="data.queues.length > 1" v-slot="x" class="sm:col-span-2" label="What is it about?" :error="form.fields.value.queueId"><select :id="x.id" v-model="ask.queueId" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby"><option :value="null">I am not sure</option><option v-for="q in data.queues" :key="q.id" :value="q.id">{{ q.name }}</option></select></FormField>
        <FormField v-slot="x" class="sm:col-span-2" label="In a few words" required :error="form.fields.value.subject"><input :id="x.id" v-model="ask.subject" class="input" maxlength="300" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <FormField v-slot="x" class="sm:col-span-2" label="Tell us more" required :error="form.fields.value.text"><textarea :id="x.id" v-model="ask.text" class="input min-h-36" maxlength="20000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <!-- A trap for programs. People never see or reach it. -->
        <div class="hidden" aria-hidden="true"><label>Leave this empty<input v-model="ask.website" name="website" tabindex="-1" autocomplete="off" /></label></div>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad sm:col-span-2">{{ form.problem.value }}</p>
        <div><UButton type="submit" icon="i-lucide-send" :disabled="form.busy.value">Send</UButton></div>
      </form>
    </section>
  </OpenFrame>
</template>

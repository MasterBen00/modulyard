<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from './api'
import { formatMoment } from './format'
import FormField from './ui/FormField.vue'
import { useForm } from './ui/form'
import { toast } from './ui/toast'

/** What someone outside the company sees when they open the address in an email. */
interface View {
  company: string; title: string; html: string; pay: string | null
  choices: { id: string; title: string; amount: string; chosen: boolean }[]
  answers: { key: string; title: string; good: boolean }[]
  comments: { name: string; text: string; at: string }[]
}
const route = useRoute()
const base = `/api/open/${encodeURIComponent(route.params.token as string)}`
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<View>(base), retry: false, refetchOnWindowFocus: false })
const form = useForm()
const name = ref('')
const note = ref('')
const chosen = ref<string[]>([])
const height = ref(700)
watch(data, (view) => { if (view) { chosen.value = view.choices.filter((c) => c.chosen).map((c) => c.id); document.title = `${view.title}, ${view.company}` } }, { immediate: true })
onMounted(() => post(`${base}/seen`).catch(() => {}))
// The document cannot run scripts, so this page measures it.
const fit = (event: Event) => { height.value = ((event.target as HTMLIFrameElement).contentDocument?.documentElement.scrollHeight ?? 700) + 8 }
const paying = useForm()
const pay = () => paying.submit(async () => { location.href = (await post<{ url: string }>(`${base}/pay`)).url })
/** What the payment page said when it sent them back here. */
const paid = computed(() => ({ yes: 'Thank you. We received your payment.', soon: 'Thank you. Your bank is still working on the payment. This can take a few days, and you do not have to do anything.', no: 'The payment was not finished, so nothing was taken.' })[route.query.paid as string])
async function send(path: string, done: string) {
  if (!(await form.submit(() => post(`${base}/${path}`, { name: name.value, note: note.value, chosen: chosen.value })))) return
  note.value = ''
  toast(done)
  await client.invalidateQueries({ queryKey: ['open', base] })
}
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-5xl px-4 py-6 sm:py-10">
    <div v-if="error" role="alert" class="panel mx-auto max-w-md p-6"><h1 class="text-lg font-semibold">This address no longer works</h1><p class="mt-2 text-sm text-quiet">{{ error.message }} Ask the company for a new one.</p></div>
    <USkeleton v-else-if="!data" class="h-[40rem] w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header class="mb-5 flex flex-wrap items-end justify-between gap-3">
        <div class="min-w-0"><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold tracking-tight break-words">{{ data.title }}</h1></div>
        <div class="flex flex-wrap gap-2">
          <UButton color="neutral" variant="outline" icon="i-lucide-download" external :to="`${base}/pdf`" target="_blank">Save as PDF</UButton>
          <UButton v-if="data.pay" icon="i-lucide-credit-card" :loading="paying.busy.value" @click="pay">Pay {{ data.pay }}</UButton>
        </div>
      </header>
      <p v-if="paying.problem.value" role="alert" class="mb-5 text-sm text-bad">{{ paying.problem.value }}</p>
      <UAlert v-if="paid" role="status" class="mb-5" :color="route.query.paid === 'no' ? 'warning' : 'success'" variant="subtle" :icon="route.query.paid === 'no' ? 'i-lucide-circle-alert' : 'i-lucide-circle-check'" :title="paid" />
      <div class="grid grid-cols-1 items-start gap-6 lg:grid-cols-[minmax(0,1fr)_20rem]">
        <div class="overflow-x-auto rounded-xl border border-line bg-white"><iframe :srcdoc="data.html" :title="data.title" sandbox="allow-same-origin" class="block w-full min-w-[40rem]" :style="{ height: `${height}px` }" @load="fit" /></div>
        <div class="space-y-6">
          <form class="panel space-y-4 p-5" novalidate @submit.prevent="send('comment', 'Comment sent')">
            <h2 class="font-semibold">{{ data.answers.length ? 'Your answer' : 'Ask or tell us something' }}</h2>
            <fieldset v-if="data.choices.length && data.answers.length" class="space-y-2 text-sm">
              <legend class="mb-1 font-medium">Would you like these too?</legend>
              <label v-for="c in data.choices" :key="c.id" class="flex cursor-pointer items-start gap-2.5"><input v-model="chosen" type="checkbox" :value="c.id" class="mt-0.5 size-4 accent-brand" /><span class="min-w-0 flex-1 break-words">{{ c.title }}</span><span class="tabular-nums">{{ c.amount }}</span></label>
            </fieldset>
            <FormField v-slot="x" label="Your name" required :error="form.fields.value.name"><input :id="x.id" v-model="name" class="input" autocomplete="name" maxlength="100" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
            <FormField v-slot="x" label="Comment" :error="form.fields.value.note"><textarea :id="x.id" v-model="note" class="input min-h-20" maxlength="5000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
            <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
            <div class="flex flex-wrap gap-2">
              <UButton v-for="a in data.answers" :key="a.key" :color="a.good ? 'primary' : 'neutral'" :variant="a.good ? 'solid' : 'outline'" :disabled="form.busy.value" @click="send(`answers/${a.key}`, 'Thank you. Your answer was sent.')">{{ a.title }}</UButton>
              <UButton type="submit" color="neutral" variant="outline" :disabled="form.busy.value">Send comment</UButton>
            </div>
          </form>
          <section v-if="data.comments.length" class="panel p-5 text-sm">
            <h2 class="mb-3 font-semibold">Comments</h2>
            <ul class="space-y-3"><li v-for="(c, i) in data.comments" :key="i"><p class="text-quiet"><span class="font-medium text-ink">{{ c.name }}</span> {{ formatMoment(c.at) }}</p><p class="whitespace-pre-wrap break-words">{{ c.text }}</p></li></ul>
          </section>
        </div>
      </div>
    </template>
  </main>
</template>

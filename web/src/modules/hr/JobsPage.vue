<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'

/** Open jobs, for everybody. */
interface Job { id: string; name: string; department: string | null; place: string | null; kind: string; pay: string | null; closesOn: string | null; about: string | null }
const route = useRoute()
const company = computed(() => route.params.company as string)
const { data, error } = useQuery({ queryKey: computed(() => ['jobs', company.value]), queryFn: () => get<{ company: string; jobs: Job[] }>(`/api/open/jobs/${encodeURIComponent(company.value)}`), retry: false })
const job = computed(() => data.value?.jobs.find((j) => j.id === route.params.id))
const kinds: Record<string, string> = { FULL_TIME: 'Full time', PART_TIME: 'Part time', TEMPORARY: 'For some time', INTERNSHIP: 'Internship' }
const facts = (j: Job) => [j.department, j.place, kinds[j.kind], j.pay].filter(Boolean).join(' · ')
watch([data, job], () => { if (data.value) document.title = `${job.value?.name ?? 'Jobs'}, ${data.value.company}` }, { immediate: true })

const empty = () => ({ name: '', email: '', phone: '', letter: '', agreed: false, website: '' })
const mine = ref(empty())
const files = ref<File[]>([])
const sent = ref(false)
const form = useForm()
watch(() => route.params.id, () => { sent.value = false; form.fields.value = {}; form.problem.value = '' })
async function send() {
  const body = new FormData()
  for (const [key, value] of Object.entries(mine.value)) body.append(key, String(value))
  for (const file of files.value) body.append('file', file)
  if (!(await form.submit(() => post(`/api/open/jobs/${company.value}/${job.value!.id}`, body)))) return
  mine.value = empty()
  files.value = []
  sent.value = true
}
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-3xl px-4 py-6 sm:py-10">
    <div v-if="error" role="alert" class="panel mx-auto max-w-md p-6"><h1 class="text-lg font-semibold">This page is not available</h1><p class="mt-2 text-sm text-quiet">{{ error.message }}</p></div>
    <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else-if="job">
      <RouterLink :to="`/jobs/${company}`" class="inline-flex min-h-11 items-center gap-1 text-sm text-quiet hover:text-ink"><UIcon name="i-lucide-arrow-left" class="size-4" />All jobs at {{ data.company }}</RouterLink>
      <h1 class="text-2xl font-semibold tracking-tight break-words">{{ job.name }}</h1>
      <p class="mt-1 text-sm text-quiet">{{ facts(job) }}</p>
      <p v-if="job.closesOn" class="mt-1 text-sm text-quiet">Apply until {{ formatDate(job.closesOn) }}</p>
      <p v-if="job.about" class="mt-6 whitespace-pre-line break-words">{{ job.about }}</p>
      <section class="panel mt-8 p-5 sm:p-6" aria-label="Apply">
        <div v-if="sent" role="status"><h2 class="mb-1 text-lg font-semibold">Thank you, we have it</h2><p class="text-sm">We will write to you when we know more.</p></div>
        <form v-else class="grid gap-4 sm:grid-cols-2" novalidate @submit.prevent="send">
          <h2 class="text-lg font-semibold sm:col-span-2">Apply for this job</h2>
          <TextField v-model="mine.name" label="Your name" required autocomplete="name" maxlength="200" :error="form.fields.value.name" />
          <TextField v-model="mine.email" label="Email" type="email" required autocomplete="email" maxlength="254" :error="form.fields.value.email" />
          <TextField v-model="mine.phone" label="Phone" type="tel" autocomplete="tel" maxlength="40" :error="form.fields.value.phone" />
          <FormField v-slot="x" label="Your CV" help="PDF or photo, up to 3 files of 5 MB" :error="form.fields.value.file"><input :id="x.id" type="file" multiple class="input" accept="application/pdf,image/jpeg,image/png,image/webp" :aria-invalid="x.invalid" :aria-describedby="x.describedby" @change="files = [...(($event.target as HTMLInputElement).files ?? [])]" /></FormField>
          <FormField v-slot="x" class="sm:col-span-2" label="About you" :error="form.fields.value.letter"><textarea :id="x.id" v-model="mine.letter" class="input min-h-36" maxlength="20000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
          <div class="hidden" aria-hidden="true"><label>Leave this empty<input v-model="mine.website" name="website" tabindex="-1" autocomplete="off" /></label></div>
          <div class="sm:col-span-2">
            <label class="flex items-start gap-3 text-sm"><input v-model="mine.agreed" type="checkbox" class="mt-0.5 size-4 shrink-0" :aria-invalid="!!form.fields.value.agreed" /><span>{{ data.company }} may keep what I send to decide about this job. If they choose somebody else, it is erased after 6 months.</span></label>
            <p v-if="form.fields.value.agreed" role="alert" class="mt-1 text-sm text-bad">{{ form.fields.value.agreed }}</p>
          </div>
          <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad sm:col-span-2">{{ form.problem.value }}</p>
          <div><UButton type="submit" icon="i-lucide-send" :disabled="form.busy.value">Send my application</UButton></div>
        </form>
      </section>
    </template>
    <template v-else>
      <p class="text-sm text-quiet">{{ data.company }}</p>
      <h1 class="text-2xl font-semibold tracking-tight">Open jobs</h1>
      <p v-if="route.params.id" role="status" class="mt-3 text-sm">That job is not open any more.</p>
      <ul v-if="data.jobs.length" class="panel mt-6 divide-y divide-line"><li v-for="j in data.jobs" :key="j.id"><RouterLink :to="`/jobs/${company}/${j.id}`" class="block px-5 py-4 hover:bg-raised"><span class="block font-medium break-words">{{ j.name }}</span><span class="text-sm text-quiet">{{ facts(j) }}</span></RouterLink></li></ul>
      <p v-else class="mt-6 text-quiet">There are no open jobs now. Please look again later.</p>
    </template>
  </main>
</template>

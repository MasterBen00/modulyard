<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate } from '../../core/format'
import { useForm } from '../../core/ui/form'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'

/** What the client of a project sees behind their link. */
interface Task { id: string; name: string; text: string | null; state: string; dueOn: string | null; milestone: boolean; ask: 'ASKED' | 'YES' | 'CHANGES' | null; note: string | null; files: { id: string; name: string; size: number }[] }
interface Page { company: string; project: string; startsOn: string | null; endsOn: string | null; tasks: Task[] }
const path = `/api/open/projects/${encodeURIComponent(useRoute().params.token as string)}`
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['open', path], queryFn: () => get<Page>(path), retry: false })
watch(data, (d) => { if (d) document.title = `${d.project}, ${d.company}` }, { immediate: true })
const robots = Object.assign(document.createElement('meta'), { name: 'robots', content: 'noindex, nofollow' })
onMounted(() => document.head.append(robots))
onBeforeUnmount(() => robots.remove())

const done = computed(() => data.value?.tasks.filter((t) => t.state === 'DONE').length ?? 0)
const asked = computed(() => data.value?.tasks.filter((t) => t.ask === 'ASKED').length ?? 0)
const states: Record<string, string> = { TODO: 'Not started', DOING: 'In work', CHECKING: 'Being checked', DONE: 'Done' }
const size = (n: number) => (n < 1_000_000 ? `${Math.max(1, Math.round(n / 1000))} KB` : `${(n / 1_000_000).toFixed(1)} MB`)

const name = ref('')
const note = ref('')
const changing = ref<string | null>(null)
const { busy, problem, fields, submit } = useForm()
async function answer(task: Task, yes: boolean) {
  changing.value = task.id
  const sent = await submit(() => post(`${path}/tasks/${task.id}`, { name: name.value, yes, note: note.value }))
  if (!sent) return
  note.value = ''
  changing.value = null
  await client.invalidateQueries({ queryKey: ['open', path] })
}
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-2xl px-4 py-8 sm:py-14">
    <div v-if="error && !data" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This link does not work</h1><p class="mt-2 text-sm text-quiet">The page may be closed. Ask the company for a new link.</p></div>
    <USkeleton v-else-if="!data" class="h-80 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <p class="mb-1 text-sm text-quiet">{{ data.company }}</p>
      <h1 class="text-2xl font-semibold tracking-tight break-words">{{ data.project }}</h1>
      <p class="mt-1 text-sm text-quiet"><template v-if="data.startsOn">Since {{ formatDate(data.startsOn) }}</template><template v-if="data.endsOn">, planned until {{ formatDate(data.endsOn) }}</template></p>
      <template v-if="data.tasks.length">
        <div class="mt-5 h-2 overflow-hidden rounded-full bg-raised" role="progressbar" aria-label="Done" :aria-valuenow="done" aria-valuemin="0" :aria-valuemax="data.tasks.length"><div class="h-full rounded-full bg-brand" :style="{ width: `${(done / data.tasks.length) * 100}%` }" /></div>
        <p class="mt-2 text-sm text-quiet">{{ done }} of {{ data.tasks.length }} done<strong v-if="asked" class="text-(--ui-text)">. {{ asked === 1 ? 'One thing waits' : `${asked} things wait` }} for your answer.</strong></p>
      </template>
      <p v-else class="panel mt-6 p-6 text-center text-sm text-quiet">Nothing to see yet. Please look again later.</p>
      <ul class="mt-6 space-y-4">
        <li v-for="t in data.tasks" :key="t.id" class="panel p-4 sm:p-5" :class="t.ask === 'ASKED' && 'border-brand'">
          <div class="flex items-start justify-between gap-3"><h2 class="min-w-0 font-semibold break-words">{{ t.name }}</h2><UBadge class="shrink-0 rounded-full" :color="t.state === 'DONE' ? 'success' : 'neutral'" variant="subtle">{{ states[t.state] }}</UBadge></div>
          <p v-if="t.dueOn && t.state !== 'DONE'" class="text-sm text-quiet">Planned for {{ formatDate(t.dueOn) }}</p>
          <p v-if="t.text" class="mt-2 text-sm whitespace-pre-line break-words">{{ t.text }}</p>
          <ul v-if="t.files.length" class="mt-3 space-y-1.5 text-sm" aria-label="Files"><li v-for="f in t.files" :key="f.id"><a class="link inline-flex items-center gap-1.5 break-all" :href="`${path}/files/${f.id}`" download><UIcon name="i-lucide-download" class="size-4 shrink-0" />{{ f.name }}</a> <span class="text-quiet">{{ size(f.size) }}</span></li></ul>
          <p v-if="t.ask === 'YES'" class="mt-3 text-sm text-success">You approved this.</p>
          <p v-else-if="t.ask === 'CHANGES'" class="mt-3 text-sm whitespace-pre-line break-words">You asked for changes: {{ t.note }}</p>
          <form v-else-if="t.ask === 'ASKED'" class="mt-4 space-y-3 border-t border-line pt-4" novalidate @submit.prevent="answer(t, true)">
            <p class="text-sm font-medium">Is this good?</p>
            <TextField v-model="name" label="Your name" required autocomplete="name" :error="changing === t.id ? fields.name : undefined" />
            <FormField v-slot="x" label="What has to change?" :error="changing === t.id ? fields.note : undefined"><textarea v-model="note" class="input" :id="x.id" rows="3" maxlength="5000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
            <p v-if="changing === t.id && problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
            <div class="flex flex-wrap gap-2"><UButton type="submit" :loading="busy">Yes, approve</UButton><UButton color="neutral" variant="outline" :disabled="busy" @click="answer(t, false)">Ask for changes</UButton></div>
          </form>
        </li>
      </ul>
    </template>
  </main>
</template>

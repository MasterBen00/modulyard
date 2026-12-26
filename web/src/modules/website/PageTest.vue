<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import type { Rec } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'

/** Shows the changes of a page to half of the visitors, and says which version works better. */
interface Test { id: string; state: string; goal: 'ORDER' | 'MESSAGE' | 'PAGE'; path: string | null; used: string | null; startedAt: string; endedAt: string | null; seenA: number; seenB: number; doneA: number; doneB: number; verdict: 'EARLY' | 'EQUAL' | 'A' | 'B'; sure: number }
const props = defineProps<{ record: Rec }>()
const client = useQueryClient()
const base = computed(() => `/api/website/pages/${props.record.id}/tests`)
const { data } = useQuery({ queryKey: computed(() => ['website-page-tests', props.record.id, props.record.version]), queryFn: () => get<Test[]>(base.value) })
const running = computed(() => data.value?.find((t) => t.state === 'RUNNING'))
const earlier = computed(() => data.value?.filter((t) => t.state !== 'RUNNING') ?? [])
const goals = { ORDER: 'They place an order', MESSAGE: 'They send a message', PAGE: 'They open another page' }
const goal = ref<Test['goal']>('ORDER')
const path = ref('')
const setting = ref(false)
const form = useForm()
const share = (done: number, seen: number) => (seen ? `${formatNumber((done * 100) / seen, 1)}%` : '0%')
const says = (t: Test) => ({ EARLY: 'Too early to tell. Wait for at least 100 visitors of each version and 20 goals.', EQUAL: 'No clear difference so far.', A: `The page as it was works better. ${t.sure}% sure.`, B: `The new version works better. ${t.sure}% sure.` })[t.verdict]
async function act(work: () => Promise<unknown>) {
  if (await form.submit(work)) setting.value = false
  await client.invalidateQueries()
}
</script>

<template>
  <section v-if="data && !record.archived && (running || earlier.length || record.values.state === 'CHANGED')" class="panel space-y-3 p-4 text-sm" aria-label="Test two versions">
    <h2 class="font-semibold">Test two versions</h2>
    <template v-if="running">
      <p class="text-quiet">Since {{ formatDate(running.startedAt) }}. What should happen: {{ goals[running.goal].toLowerCase() }}{{ running.path ? `, ${running.path}` : '' }}.</p>
      <table class="w-full tabular-nums"><thead><tr class="border-b border-line text-left text-quiet"><th class="py-1.5 font-normal">Version</th><th class="py-1.5 text-right font-normal">Visitors</th><th class="py-1.5 text-right font-normal">Goal</th><th class="py-1.5 text-right font-normal">Share</th></tr></thead>
        <tbody class="divide-y divide-line"><tr><td class="py-1.5">As it was</td><td class="text-right">{{ formatNumber(running.seenA) }}</td><td class="text-right">{{ formatNumber(running.doneA) }}</td><td class="text-right font-medium">{{ share(running.doneA, running.seenA) }}</td></tr><tr><td class="py-1.5">New version</td><td class="text-right">{{ formatNumber(running.seenB) }}</td><td class="text-right">{{ formatNumber(running.doneB) }}</td><td class="text-right font-medium">{{ share(running.doneB, running.seenB) }}</td></tr></tbody></table>
      <p class="font-medium">{{ says(running) }}</p>
      <div v-if="can('website.page.publish')" class="flex flex-wrap gap-2">
        <UButton size="sm" color="neutral" variant="outline" :loading="form.busy.value" @click="act(() => post(`${base}/${running!.id}/end`, { use: 'A' }))">Keep it as it was</UButton>
        <UButton size="sm" color="neutral" variant="outline" :loading="form.busy.value" @click="act(() => post(`${base}/${running!.id}/end`, { use: 'B' }))">Use the new version</UButton>
      </div>
    </template>
    <template v-else-if="record.values.state === 'CHANGED' && can('website.page.publish')">
      <p class="text-quiet">Not sure about your changes? Show them to half of the visitors and see which version works better.</p>
      <UButton v-if="!setting" size="sm" color="neutral" variant="outline" @click="setting = true">Set up a test</UButton>
      <form v-else class="space-y-3" novalidate @submit.prevent="act(() => post(base, { goal, path }))">
        <FormField v-slot="x" label="What should visitors do more often?" :error="form.fields.value.goal"><select :id="x.id" v-model="goal" class="input"><option v-for="(title, key) in goals" :key="key" :value="key">{{ title }}</option></select></FormField>
        <TextField v-if="goal === 'PAGE'" v-model="path" label="Which page" help="Such as /contact" :error="form.fields.value.path" />
        <UButton type="submit" size="sm" :loading="form.busy.value">Start the test</UButton>
      </form>
    </template>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
    <details v-if="earlier.length"><summary class="cursor-pointer font-medium">Earlier tests ({{ earlier.length }})</summary><ul class="mt-2 divide-y divide-line"><li v-for="t in earlier" :key="t.id" class="py-2">{{ formatDate(t.startedAt) }}: {{ share(t.doneA, t.seenA) }} against {{ share(t.doneB, t.seenB) }} with the new version. <span class="text-quiet">{{ t.used === 'B' ? 'The new version was used.' : t.used === 'A' ? 'The page stayed as it was.' : 'Ended because the page was published or taken offline.' }}</span></li></ul></details>
  </section>
</template>

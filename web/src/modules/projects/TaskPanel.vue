<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, Problem, put } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import { newWith, type Rec, type RecordType, type Values } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt, toast } from '../../core/ui/toast'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Small { id: string; name: string; state: string; dueOn: string | null; late: boolean }
interface Around { mine: boolean; parts: Small[]; waitsFor: Small[]; holdsUp: Small[]; hours: string }
const client = useQueryClient()
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'around', props.record.version]), queryFn: () => get<Around>(`/api/projects/tasks/${props.record.id}`) })
const states = computed(() => props.type.fields.find((f) => f.name === 'state')!.choices)
const titleOf = (state: string) => states.value.find((s) => s.value === state)?.title
const checks = computed(() => (props.record.values.checklist ?? []) as Values[])
const may = computed(() => !props.record.archived && (data.value?.mine || props.type.canEdit))
const busy = ref(false)
interface Step { name: string; state: string; mine: boolean }
const { data: steps } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'steps']), queryFn: () => get<Step[]>(`/api/projects/tasks/${props.record.id}/steps`) })
const move = (step: string) => progress({ step })
async function progress(change: { state?: string; done?: unknown[]; step?: string }) {
  busy.value = true
  // There is no form here to mark, so the reason is said at once.
  await put(`/api/projects/tasks/${props.record.id}${change.step ? '/steps' : ''}`, { version: props.record.version, ...change }).catch((e: Error) => toast((e instanceof Problem && Object.values(e.fields)[0]) || e.message, true))
  await Promise.all([client.invalidateQueries({ queryKey: ['record', props.type.key, props.record.id] }), client.invalidateQueries({ queryKey: ['list'] }), client.invalidateQueries({ queryKey: ['side'] })])
  busy.value = false
}
const tick = (line: Values) => progress({ done: checks.value.filter((c) => (c === line ? !c.done : c.done)).map((c) => c.id) })
const place = computed(() => ({ projectId: props.record.values.projectId }))
const labels = computed(() => ({ projectId: props.record.labels.projectId ?? '' }))
const name = computed(() => props.record.values.name as string)
const start = async () => { if (await attempt(() => post('/api/projects/timer', { projectId: props.record.values.projectId, taskId: props.record.id }), 'Timer started')) await client.invalidateQueries({ queryKey: ['list', 'timer'] }) }
// Files the client may have, chosen one by one.
interface ClientFile { id: string; name: string; shown: boolean }
const sees = computed(() => !!props.record.values.clientSees)
const { data: files } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'client-files']), queryFn: () => get<ClientFile[]>(`/api/projects/tasks/${props.record.id}/client-files`), enabled: sees })
async function show(file: ClientFile) {
  await attempt(() => put(`/api/projects/tasks/${props.record.id}/client-files`, { ids: files.value!.filter((f) => (f === file ? !f.shown : f.shown)).map((f) => f.id) }))
  await client.invalidateQueries({ queryKey: ['side', props.type.key, props.record.id] })
}
const groups = computed(() => [{ title: 'Subtasks', rows: data.value?.parts }, { title: 'Waits for', rows: data.value?.waitsFor }, { title: 'Holds up', rows: data.value?.holdsUp }].filter((g) => g.rows?.length))
</script>

<template>
  <section v-if="data" class="panel space-y-4 p-4 text-sm" aria-label="Progress">
    <div v-if="may && steps?.length" class="flex flex-wrap gap-1.5" role="group" aria-label="Step">
      <button v-for="s in steps" :key="s.name" type="button" class="rounded-lg border px-2.5 py-1.5 disabled:opacity-50" :class="record.values.step === s.name ? 'border-brand bg-brand/10 font-medium text-brand' : 'border-line hover:border-edge hover:bg-raised'" :aria-pressed="record.values.step === s.name" :title="s.mine ? titleOf(s.state) : 'Only another role may move tasks here'" :disabled="busy || (!s.mine && record.values.step !== s.name)" @click="record.values.step !== s.name && move(s.name)">{{ s.name }}</button>
    </div>
    <div v-else-if="may" class="grid grid-cols-4 overflow-hidden rounded-lg border border-line" role="group" aria-label="State">
      <button v-for="s in states" :key="s.value" type="button" class="border-l border-line px-1 py-2 first:border-l-0" :class="record.values.state === s.value ? 'bg-brand/10 font-medium text-brand' : 'hover:bg-raised'" :aria-pressed="record.values.state === s.value" :disabled="busy" @click="record.values.state !== s.value && progress({ state: s.value })">{{ s.title }}</button>
    </div>
    <ul v-if="checks.length" class="space-y-2" aria-label="Checklist">
      <li v-for="c in checks" :key="c.id as string"><label class="flex items-start gap-2.5"><input type="checkbox" :checked="!!c.done" :disabled="!may || busy" @change="tick(c)" /><span class="min-w-0 break-words" :class="{ 'text-quiet line-through': c.done }">{{ c.text }}</span></label></li>
    </ul>
    <p class="text-quiet">{{ formatNumber(data.hours) }}<template v-if="record.values.plannedHours"> of {{ formatNumber(record.values.plannedHours as string) }} planned</template> hours worked</p>
    <div v-for="g in groups" :key="g.title">
      <h2 class="mb-1 font-semibold">{{ g.title }}</h2>
      <ul class="space-y-1.5"><li v-for="t in g.rows" :key="t.id" class="flex justify-between gap-3"><RouterLink :to="`/r/projects.task/${t.id}`" class="link min-w-0 break-words">{{ t.name }}</RouterLink><span class="shrink-0 text-right" :class="t.late ? 'text-bad' : 'text-quiet'">{{ titleOf(t.state) }}<template v-if="t.dueOn && t.state !== 'DONE'">, {{ formatDate(t.dueOn) }}</template></span></li></ul>
    </div>
    <div v-if="!record.archived" class="flex flex-wrap gap-2">
      <template v-if="can('projects.time.create')"><UButton color="neutral" variant="outline" icon="i-lucide-play" @click="start">Start timer</UButton><UButton color="neutral" variant="outline" icon="i-lucide-clock" :to="newWith('projects.time', { ...place, taskId: record.id }, { ...labels, taskId: name })">Enter time</UButton></template>
      <UButton v-if="type.canCreate" color="neutral" variant="outline" icon="i-lucide-plus" :to="newWith('projects.task', { ...place, partOfId: record.id }, { ...labels, partOfId: name })">Add subtask</UButton>
    </div>
  </section>
  <section v-if="sees" class="panel space-y-3 p-4 text-sm" aria-label="For the client">
    <h2 class="font-semibold">For the client</h2>
    <p v-if="record.values.clientAnswer === 'YES'" class="text-success">The client approved this.</p>
    <p v-else-if="record.values.clientAnswer === 'CHANGES'" class="text-bad">The client asks for changes.</p>
    <p v-else class="text-quiet">{{ record.values.clientAnswer ? 'The client was asked to approve this.' : 'The client sees the name, the state, the due date and "What the client reads".' }}</p>
    <p v-if="record.values.clientNote" class="whitespace-pre-line break-words">{{ record.values.clientNote }}</p>
    <fieldset v-if="files?.length" :disabled="!type.canEdit || record.archived"><legend class="mb-1.5 font-medium">Files the client gets</legend><label v-for="f in files" :key="f.id" class="flex items-start gap-2.5 py-1"><input type="checkbox" :checked="f.shown" @change="show(f)" /><span class="min-w-0 break-words">{{ f.name }}</span></label></fieldset>
  </section>
</template>

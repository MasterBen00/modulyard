<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, put } from '../../core/api'
import { formatDate, formatMoment, today } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import EmailDialog from './EmailDialog.vue'
import { useRefresh } from './refresh'

/** Everything that happened with a lead or deal, and what is planned. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Moment { kind: string; title: string | null; text: string | null; person: string | null; at: string; date: string | null; time: string | null; minutes: number | null; place: string | null; done: boolean; activity: string | null; task: string | null; mayFinish: boolean }
const refresh = useRefresh()
const { data, error } = useQuery({ queryKey: computed(() => ['crm', 'timeline', props.record.id, props.record.version]), queryFn: () => get<{ planned: Moment[]; past: Moment[]; more: boolean }>(`/api/m/crm/timeline/${props.type.key}/${props.record.id}`) })
const kinds: Record<string, { title: string; icon: string }> = {
  CALL: { title: 'Call', icon: 'i-lucide-phone' }, MEETING: { title: 'Meeting', icon: 'i-lucide-users' }, EMAIL: { title: 'Email', icon: 'i-lucide-mail' }, NOTE: { title: 'Note', icon: 'i-lucide-sticky-note' },
  TASK: { title: 'Task', icon: 'i-lucide-square-check' }, COMMENT: { title: 'Comment', icon: 'i-lucide-message-square' }, STAGE: { title: 'Stage', icon: 'i-lucide-milestone' },
}
const choices = computed(() => ['CALL', 'MEETING', 'EMAIL', 'NOTE', 'TASK'].filter((k) => k === 'TASK' || can('crm.activity.create')))
const adding = ref<string | null>(null)
const writing = ref(false)
const form = useForm()
const start = () => ({ name: '', date: today(), time: '', minutes: '', place: '', note: '', done: true })
const values = ref(start())
function open(kind: string) {
  if (adding.value === kind) return void (adding.value = null)
  values.value = start()
  form.fields.value = {}
  form.problem.value = ''
  adding.value = kind
}
const past = computed(() => values.value.date <= today())
async function add() {
  const v = values.value
  const work = adding.value === 'TASK'
    ? () => post(`/api/records/${props.type.key}/${props.record.id}/tasks`, { title: v.name, dueOn: v.date || null })
    : () => post('/api/records/crm.activity', { kind: adding.value, name: v.name || (adding.value === 'NOTE' ? v.note.split('\n')[0]!.slice(0, 80) : ''), date: v.date || null, time: v.time || null, minutes: v.minutes || null, place: v.place || null, note: v.note || null, done: adding.value === 'NOTE' || (past.value && v.done), [props.type.key === 'crm.lead' ? 'leadId' : 'dealId']: props.record.id })
  if (!(await form.submit(work))) return
  toast('Added')
  adding.value = null
  await refresh()
}
async function finish(m: Moment) {
  if (await attempt(() => (m.task ? put(`/api/tasks/${m.task}`, { done: true }) : post(`/api/records/crm.activity/${m.activity}/actions/done`)), 'Done')) await refresh()
}
const when = (m: Moment) => (m.date ? [formatDate(m.date), m.time, m.minutes && `${m.minutes} minutes`].filter(Boolean).join(', ') : m.done ? formatMoment(m.at) : 'No date')
const late = (m: Moment) => !m.done && !!m.date && m.date < today()
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Timeline">
    <div class="mb-3 flex items-center justify-between gap-2">
      <h2 class="font-semibold">Timeline</h2>
      <UButton v-if="can('crm.email.send') && type.canEdit && !record.archived" size="sm" color="neutral" variant="outline" icon="i-lucide-send" @click="writing = true">Write an email</UButton>
    </div>
    <div v-if="!record.archived" class="flex flex-wrap gap-1.5" role="group" aria-label="Add to the timeline">
      <UButton v-for="k in choices" :key="k" size="sm" color="neutral" :variant="adding === k ? 'solid' : 'soft'" :icon="kinds[k]!.icon" :aria-pressed="adding === k" @click="open(k)">{{ kinds[k]!.title }}</UButton>
    </div>
    <form v-if="adding" class="mt-4 space-y-4 border-b border-line pb-4" novalidate @submit.prevent="add">
      <TextField v-if="adding !== 'NOTE'" v-model="values.name" label="What" :error="form.fields.value.name ?? form.fields.value.title" maxlength="200" />
      <div v-if="adding !== 'NOTE'" class="grid grid-cols-2 gap-3">
        <TextField v-model="values.date" :label="adding === 'TASK' ? 'Due' : 'Date'" type="date" :error="form.fields.value.date ?? form.fields.value.dueOn" />
        <TextField v-if="adding !== 'TASK'" v-model="values.time" label="Time" type="time" :error="form.fields.value.time" />
      </div>
      <div v-if="adding === 'MEETING' || adding === 'CALL'" class="grid grid-cols-2 gap-3">
        <TextField v-model="values.minutes" label="Minutes" inputmode="numeric" :error="form.fields.value.minutes" />
        <TextField v-if="adding === 'MEETING'" v-model="values.place" label="Place" :error="form.fields.value.place" />
      </div>
      <FormField v-if="adding !== 'TASK'" v-slot="x" label="Note" :error="form.fields.value.note"><textarea :id="x.id" v-model="values.note" class="input min-h-20" :aria-describedby="x.describedby" /></FormField>
      <label v-if="past && !['NOTE', 'TASK'].includes(adding)" class="flex items-center gap-2.5 font-medium"><input v-model="values.done" type="checkbox" />This has happened</label>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Add {{ kinds[adding]!.title.toLowerCase() }}</UButton>
    </form>
    <p v-if="error" role="alert" class="mt-4 text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="mt-4 h-24" aria-label="Loading" />
    <p v-else-if="!data.planned.length && !data.past.length" class="mt-4 text-quiet">Nothing happened yet. Add a call, a meeting or a note.</p>
    <template v-for="part in [{ title: 'Planned', rows: data?.planned }, { title: 'Before', rows: data?.past }]" :key="part.title">
      <template v-if="part.rows?.length">
        <h3 class="mt-4 mb-2 text-quiet">{{ part.title }}</h3>
        <ul class="space-y-3">
          <li v-for="(m, i) in part.rows" :key="i" class="flex items-start gap-2.5">
            <UIcon :name="kinds[m.kind]!.icon" class="mt-0.5 size-4 shrink-0 text-quiet" :aria-label="kinds[m.kind]!.title" />
            <div class="min-w-0 flex-1">
              <p v-if="m.kind === 'STAGE'" class="break-words">Moved to <span class="font-medium">{{ m.title }}</span></p>
              <p v-else-if="m.title" class="font-medium break-words"><RouterLink v-if="m.activity" :to="`/r/crm.activity/${m.activity}`" class="hover:underline">{{ m.title }}</RouterLink><template v-else>{{ m.title }}</template></p>
              <p v-if="m.text" class="line-clamp-6 whitespace-pre-wrap break-words">{{ m.text }}</p>
              <p class="break-words text-quiet"><span :class="late(m) && 'text-bad'">{{ when(m) }}</span><template v-if="m.place">, {{ m.place }}</template><template v-if="m.person">, {{ m.person }}</template></p>
            </div>
            <UButton v-if="!m.done && (m.task || m.mayFinish)" size="sm" color="neutral" variant="outline" :aria-label="`Done: ${m.title}`" @click="finish(m)">Done</UButton>
          </li>
        </ul>
      </template>
    </template>
    <p v-if="data?.more" class="mt-3 text-quiet">Only the newest are shown. See Activities for all.</p>
    <EmailDialog v-if="writing" :type="type.key" :id="record.id" @close="writing = false" />
  </section>
</template>

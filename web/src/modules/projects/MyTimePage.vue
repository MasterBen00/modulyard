<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { formatDate, formatNumber } from '../../core/format'
import { newKey } from '../../core/offline'
import { me } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import OfflinePage from '../../core/ui/OfflinePage.vue'
import TextField from '../../core/ui/TextField.vue'
import { attempt } from '../../core/ui/toast'
import { hoursOf, myTime, quarters, type Entry, type Phone } from './myTime'

/** Hours of whoever holds this phone, by hand or with a clock. It opens and works without a connection. */
const work = myTime()
const empty = () => ({ projectId: '', taskId: '', date: '', hours: '', note: '' })
const draft = ref(empty())
const problem = ref('')
const known = computed<Phone | null>(() => work.shown.value)
const project = computed(() => known.value?.projects.find((p) => p.id === draft.value.projectId))
const name = (e: Entry) => { const p = known.value?.projects.find((x) => x.id === e.projectId); return { project: p?.name ?? 'A closed project', task: p?.tasks.find((t) => t.id === e.taskId)?.name } }
const days = computed(() => [...new Set(known.value?.entries.map((e) => e.date))].map((date) => { const entries = known.value!.entries.filter((e) => e.date === date); return { date, entries, sum: entries.reduce((n, e) => n + Number(e.hours), 0) } }))

// The clock runs on this phone, so it also goes on while the browser is closed.
const CLOCK = `my-time-${me.value?.companyId}-${me.value?.userId}`
const since = ref(Number(localStorage.getItem(CLOCK)) || 0)
const now = ref(Date.now())
const tick = window.setInterval(() => { now.value = Date.now() }, 1000)
onBeforeUnmount(() => clearInterval(tick))
const running = computed(() => { const s = Math.max(0, Math.floor((now.value - since.value) / 1000)); return [Math.floor(s / 3600), Math.floor(s / 60) % 60, s % 60].map((n) => String(n).padStart(2, '0')).join(':') })
function clock() {
  if (since.value) {
    draft.value.hours = quarters(since.value, Date.now())
    since.value = 0
    localStorage.removeItem(CLOCK)
  } else {
    since.value = now.value = Date.now()
    localStorage.setItem(CLOCK, String(since.value))
  }
}

async function save(today: string) {
  const hours = hoursOf(draft.value.hours)
  problem.value = !draft.value.projectId ? 'Choose a project.' : !hours ? 'Enter the hours, such as 1.5 or 1:30.' : ''
  if (problem.value) return
  const entry: Entry = { key: newKey(), date: draft.value.date || today, projectId: draft.value.projectId, taskId: draft.value.taskId || null, hours: hours!, note: draft.value.note.trim() || null, state: 'DRAFT' }
  if (await attempt(() => work.add(`${hours} hours on ${name(entry).project}`, entry.key, entry))) draft.value = { ...empty(), projectId: entry.projectId }
}
const states: Record<string, string> = { DRAFT: 'Not sent', SENT: 'Waiting for approval', APPROVED: 'Approved' }
</script>

<template>
  <OfflinePage title="My hours" :work>
    <template #default="{ known: phone }">
      <p v-if="!phone.projects.length" class="panel p-6 text-center text-sm text-quiet">There is no open project that you can write hours on.</p>
      <form v-else class="panel space-y-4 p-4" novalidate @submit.prevent="save(phone.today)">
        <div class="flex items-center justify-between gap-3"><UButton size="lg" class="min-h-11" :color="since ? 'error' : 'neutral'" :variant="since ? 'solid' : 'outline'" :icon="since ? 'i-lucide-square' : 'i-lucide-play'" @click="clock">{{ since ? 'Stop the clock' : 'Start the clock' }}</UButton><span v-if="since" class="text-xl font-semibold tabular-nums" role="timer">{{ running }}</span></div>
        <FormField v-slot="x" label="Project"><select :id="x.id" v-model="draft.projectId" class="input min-h-11" @change="draft.taskId = ''"><option value="">Choose</option><option v-for="p in phone.projects" :key="p.id" :value="p.id">{{ p.name }}</option></select></FormField>
        <FormField v-if="project?.tasks.length" v-slot="x" label="Task"><select :id="x.id" v-model="draft.taskId" class="input min-h-11"><option value="">No task</option><option v-for="t in project.tasks" :key="t.id" :value="t.id">{{ t.name }}</option></select></FormField>
        <div class="grid grid-cols-2 gap-3"><TextField v-model="draft.hours" label="Hours" inputmode="decimal" /><FormField v-slot="x" label="Day"><input :id="x.id" type="date" class="input min-h-11" :value="draft.date || phone.today" :max="phone.today" @input="draft.date = ($event.target as HTMLInputElement).value" /></FormField></div>
        <TextField v-model="draft.note" label="What you did" maxlength="1000" />
        <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
        <UButton type="submit" size="xl" block class="min-h-13">Save</UButton>
      </form>
      <section v-for="d in days" :key="d.date" class="panel overflow-hidden text-sm" :aria-label="formatDate(d.date)">
        <h2 class="flex justify-between gap-3 border-b border-line px-4 py-2.5 font-semibold"><span>{{ formatDate(d.date) }}</span><span class="tabular-nums">{{ formatNumber(d.sum) }} h</span></h2>
        <ul class="divide-y divide-line"><li v-for="e in d.entries" :key="e.key" class="flex justify-between gap-3 px-4 py-2.5"><span class="min-w-0"><span class="block break-words">{{ name(e).project }}</span><span v-if="name(e).task || e.note" class="block break-words text-quiet">{{ [name(e).task, e.note].filter(Boolean).join(': ') }}</span></span><span class="shrink-0 text-right"><span class="block tabular-nums">{{ formatNumber(e.hours) }}</span><span class="block text-xs text-quiet">{{ states[e.state] }}</span></span></li></ul>
      </section>
    </template>
  </OfflinePage>
</template>

<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, ref } from 'vue'
import { get, post, remove } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { clock, readHours } from './days'

interface Timer { project: string; projectName: string; task: string | null; taskName: string | null; note: string | null; startedAt: string }
const client = useQueryClient()
const { data } = useQuery({ queryKey: ['list', 'timer'], queryFn: () => get<{ timer: Timer | null }>('/api/projects/timer') })
const now = ref(Date.now())
const tick = window.setInterval(() => { now.value = Date.now() }, 1000)
onBeforeUnmount(() => clearInterval(tick))
const timer = computed(() => data.value?.timer)
const passed = computed(() => (timer.value ? Math.max(0, (now.value - Date.parse(timer.value.startedAt)) / 1000) : 0))

const form = useForm()
const project = ref<string | null>(null)
const task = ref<string | null>(null)
const note = ref('')
const hours = ref('')
const refresh = () => client.invalidateQueries({ queryKey: ['list'] })
async function start() {
  if (await form.submit(() => post('/api/projects/timer', { projectId: project.value, taskId: task.value, note: note.value }))) { note.value = ''; hours.value = '' }
  await refresh()
}
async function stop() {
  if (await form.submit(() => post('/api/projects/timer/stop', { hours: hours.value ? readHours(hours.value) ?? hours.value : null }))) { toast('Added to your week'); hours.value = '' }
  await refresh()
}
async function discard() {
  if (window.confirm('Throw away this time?') && await attempt(() => remove('/api/projects/timer'), 'Thrown away')) { form.problem.value = ''; form.fields.value = {} }
  await refresh()
}
</script>

<template>
  <section class="panel mb-6 p-4" aria-label="Timer">
    <form v-if="timer" class="flex flex-wrap items-center gap-x-5 gap-y-3" @submit.prevent="stop">
      <p class="flex items-center gap-2.5 text-2xl font-semibold tabular-nums" role="timer"><span class="size-2.5 animate-pulse rounded-full bg-bad" aria-hidden="true" />{{ clock(passed) }}</p>
      <div class="min-w-0 flex-1 basis-48 text-sm"><p class="font-medium break-words">{{ timer.projectName }}<template v-if="timer.taskName">: {{ timer.taskName }}</template></p><p class="break-words text-quiet">{{ timer.note ?? 'Running' }}</p></div>
      <input v-if="form.fields.value.hours" v-model="hours" class="input w-36" placeholder="Hours, as 1:30" inputmode="decimal" aria-label="Hours really worked" />
      <div class="flex gap-2"><UButton type="submit" icon="i-lucide-square" :disabled="form.busy.value">Stop</UButton><UButton color="neutral" variant="outline" @click="discard">Discard</UButton></div>
    </form>
    <form v-else class="grid items-start gap-3 sm:grid-cols-2 lg:grid-cols-[1fr_1fr_1.4fr_auto]" @submit.prevent="start">
      <LinkInput id="timer-project" v-model="project" link-to="projects.project" name="Project for the timer" placeholder="Project" :invalid="!!form.fields.value.projectId" @picked="task = null" />
      <LinkInput id="timer-task" :key="project ?? ''" v-model="task" link-to="projects.task" :where="project ? `projectId=${project}` : null" name="Task for the timer" placeholder="Task, if any" :disabled="!project" />
      <input v-model="note" class="input" aria-label="What are you doing?" placeholder="What are you doing?" maxlength="1000" />
      <UButton type="submit" icon="i-lucide-play" class="justify-center" :disabled="!project || form.busy.value">Start timer</UButton>
    </form>
    <p v-if="form.problem.value" role="alert" class="mt-3 text-sm text-bad">{{ Object.values(form.fields.value)[0] ?? form.problem.value }}</p>
  </section>
</template>

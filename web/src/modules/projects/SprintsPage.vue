<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, put } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import { newWith } from '../../core/records/types'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import BurndownChart from './BurndownChart.vue'

interface Card { id: string; version: number; name: string; state: string; priority: string; points: number | null; dueOn: string | null; people: string[] }
interface One { id: string; name: string; goal: string | null; startsOn: string; endsOn: string; state: string; points: number; done: number; tasks: Card[] }
interface Board { name: string; sprints: One[]; backlog: Card[]; burn: { name: string; total: number; days: { day: string; left: number | null }[] } | null; past: { id: string; name: string; planned: number; done: number; left: number }[]; speed: number | null; more: boolean }
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const id = computed(() => (route.params.id as string) || null)
const { data, error } = useQuery({ queryKey: computed(() => ['list', 'sprints', id.value]), queryFn: () => get<Board>(`/api/projects/${id.value}/sprints`), enabled: computed(() => !!id.value), retry: false })
const pick = (option: { id: string } | null) => { if (option) void router.push(`/projects/sprints/${option.id}`) }

const lists = computed(() => [...(data.value?.sprints ?? []).map((s) => ({ key: s.id as string | null, title: s.name, sprint: s as One | null, tasks: s.tasks })), { key: null, title: 'Backlog', sprint: null, tasks: data.value?.backlog ?? [] }])
const states: Record<string, string> = { TODO: 'To do', DOING: 'Doing', CHECKING: 'Checking', DONE: 'Done' }
const priorities: Record<string, string> = { LOW: 'Low', HIGH: 'High', URGENT: 'Urgent' }
const movable = computed(() => can('projects.task.edit'))
const busy = ref(false)
const dragged = ref<{ card: Card; from: string | null } | null>(null)
async function run(work: () => Promise<unknown>, done?: string) {
  busy.value = true
  await attempt(work, done)
  await client.invalidateQueries({ queryKey: ['list'] })
  busy.value = false
}
const change = (card: Card, values: Record<string, unknown>) => run(() => put(`/api/records/projects.task/${card.id}`, { version: card.version, values }))
const say = (card: Card, state: string) => run(() => put(`/api/projects/tasks/${card.id}`, { version: card.version, state }))
function drop(to: string | null) {
  const it = dragged.value
  dragged.value = null
  if (it && it.from !== to) void change(it.card, { sprintId: to })
}
const step = (sprint: One, action: string) => {
  if (action === 'finish' && !window.confirm(`Finish ${sprint.name}? Open tasks go to the next sprint, or back to the backlog.`)) return
  void run(() => post(`/api/records/projects.sprint/${sprint.id}/actions/${action}`), action === 'start' ? 'The sprint has started' : 'The sprint is finished')
}
const add = (sprint: One | null) => newWith('projects.task', { projectId: id.value, sprintId: sprint?.id }, { projectId: data.value!.name, sprintId: sprint?.name ?? '' })
</script>

<template>
  <PageHeader :title="data ? data.name : 'Sprints and backlog'" :note="data ? 'Sprints and backlog' : 'Plan work in short stretches, and see how fast it gets done.'" :back="id ? { to: `/r/projects.project/${id}`, title: 'Project' } : undefined">
    <UButton v-if="id && data && can('projects.sprint.create')" icon="i-lucide-plus" :to="newWith('projects.sprint', { projectId: id }, { projectId: data.name })">Add sprint</UButton>
  </PageHeader>
  <div class="mb-6 max-w-sm"><LinkInput id="sprint-project" :key="id ?? ''" :model-value="id" :label="data?.name" link-to="projects.project" name="Project" placeholder="Choose a project" @picked="pick" /></div>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="id && !data" class="h-72 rounded-xl" aria-label="Loading" />
  <div v-else-if="data" class="grid gap-6 xl:grid-cols-[minmax(0,1fr)_24rem]">
    <div class="min-w-0 space-y-6">
      <section v-for="list in lists" :key="list.key ?? ''" class="panel" :aria-label="list.title" @dragover.prevent @drop.prevent="drop(list.key)">
        <div class="flex flex-wrap items-start justify-between gap-3 border-b border-line p-4">
          <div class="min-w-0">
            <h2 class="font-semibold"><RouterLink v-if="list.sprint" class="hover:underline" :to="`/r/projects.sprint/${list.key}`">{{ list.title }}</RouterLink><template v-else>{{ list.title }}</template><UBadge v-if="list.sprint?.state === 'RUNNING'" class="ml-2 rounded-full" variant="subtle">Running</UBadge></h2>
            <p v-if="list.sprint" class="text-sm text-quiet">{{ formatDate(list.sprint.startsOn) }} to {{ formatDate(list.sprint.endsOn) }}, {{ list.sprint.state === 'RUNNING' ? `${formatNumber(list.sprint.done)} of ${formatNumber(list.sprint.points)}` : formatNumber(list.sprint.points) }} points<template v-if="data.speed && list.sprint.state === 'PLANNED' && list.sprint.points > data.speed"><span class="text-bad">, more than usual</span></template></p>
            <p v-else class="text-sm text-quiet">Open tasks without a sprint.</p>
            <p v-if="list.sprint?.goal" class="mt-1 text-sm">{{ list.sprint.goal }}</p>
          </div>
          <div class="flex gap-2">
            <UButton v-if="list.sprint && can('projects.sprint.edit')" size="sm" color="neutral" variant="outline" :disabled="busy" @click="step(list.sprint, list.sprint.state === 'RUNNING' ? 'finish' : 'start')">{{ list.sprint.state === 'RUNNING' ? 'Finish' : 'Start' }}</UButton>
            <UButton v-if="can('projects.task.create')" size="sm" color="neutral" variant="outline" icon="i-lucide-plus" :to="add(list.sprint)" :aria-label="`Add a task to ${list.title}`">Task</UButton>
          </div>
        </div>
        <ul class="divide-y divide-line">
          <li v-for="t in list.tasks" :key="t.id" class="flex flex-wrap items-center gap-x-3 gap-y-2 px-4 py-3 text-sm" :draggable="movable" :class="movable && 'cursor-grab'" @dragstart="dragged = { card: t, from: list.key }" @dragend="dragged = null">
            <div class="min-w-0 grow basis-56">
              <RouterLink :to="`/r/projects.task/${t.id}`" class="font-medium break-words hover:underline" :class="t.state === 'DONE' && 'text-quiet line-through'" draggable="false">{{ t.name }}</RouterLink>
              <p class="text-quiet">{{ [priorities[t.priority], ...t.people, t.dueOn && `due ${formatDate(t.dueOn)}`].filter(Boolean).join(', ') }}</p>
            </div>
            <UBadge color="neutral" variant="outline" class="rounded-full tabular-nums" :aria-label="t.points === null ? 'No points' : `${t.points} points`">{{ t.points ?? '–' }}</UBadge>
            <select class="input w-auto" :aria-label="`State of ${t.name}`" :value="t.state" :disabled="busy" @change="say(t, ($event.target as HTMLSelectElement).value)"><option v-for="(title, key) in states" :key="key" :value="key">{{ title }}</option></select>
            <select v-if="movable" class="input w-auto max-w-40" :aria-label="`Sprint of ${t.name}`" :value="list.key ?? ''" :disabled="busy" @change="change(t, { sprintId: ($event.target as HTMLSelectElement).value || null })"><option v-for="l in lists" :key="l.key ?? ''" :value="l.key ?? ''">{{ l.title }}</option></select>
          </li>
          <li v-if="!list.tasks.length" class="px-4 py-6 text-center text-sm text-quiet">{{ list.sprint ? 'No tasks yet. Move some here from the backlog.' : 'Nothing waits.' }}</li>
        </ul>
      </section>
      <p v-if="data.more" class="text-sm text-quiet">Only the first 300 tasks of a list are shown.</p>
    </div>
    <div class="space-y-6">
      <section v-if="data.burn" class="panel p-4" aria-label="Burndown"><h2 class="mb-2 font-semibold">{{ data.burn.name }}</h2><BurndownChart v-bind="data.burn" /></section>
      <section v-if="data.past.length" class="panel p-4 text-sm" aria-label="Finished sprints">
        <h2 class="font-semibold">Finished sprints</h2>
        <p class="mt-1 text-quiet">About {{ formatNumber(data.speed ?? 0) }} points get done in one sprint.</p>
        <table class="mt-3 w-full tabular-nums"><thead><tr class="text-left text-quiet"><th class="py-1 font-medium">Sprint</th><th class="text-right font-medium">Planned</th><th class="text-right font-medium">Done</th></tr></thead><tbody><tr v-for="p in data.past" :key="p.id" class="border-t border-line"><td class="py-1.5"><RouterLink class="link" :to="`/r/projects.sprint/${p.id}`">{{ p.name }}</RouterLink></td><td class="text-right">{{ formatNumber(p.planned) }}</td><td class="text-right">{{ formatNumber(p.done) }}</td></tr></tbody></table>
      </section>
      <p class="px-1 text-sm text-quiet">A task without points counts as one.</p>
    </div>
  </div>
</template>

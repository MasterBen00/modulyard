<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import { newWith } from '../../core/records/types'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { addDays, asTree, daysBetween, mondayOf, shortDay } from './days'

interface Bar { id: string; name: string; partOf: string | null; state: string; startsOn: string | null; dueOn: string | null; milestone: boolean; late: boolean; people: string[]; waitsFor: string[] }
interface Timeline { name: string; today: string; startsOn: string; endsOn: string | null; tasks: Bar[]; total: number }
const HEIGHT = 44
const route = useRoute()
const router = useRouter()
const id = computed(() => (route.params.id as string) || null)
const { data, error } = useQuery({ queryKey: computed(() => ['list', 'timeline', id.value]), queryFn: () => get<Timeline>(`/api/projects/${id.value}/timeline`), enabled: computed(() => !!id.value), retry: false })

const dated = computed(() => asTree((data.value?.tasks ?? []).filter((t) => t.startsOn || t.dueOn)))
const undated = computed(() => (data.value?.tasks ?? []).filter((t) => !t.startsOn && !t.dueOn))
const range = computed(() => {
  const all = dated.value.flatMap((t) => [t.startsOn, t.dueOn]).concat(data.value?.startsOn ?? null, data.value?.endsOn ?? null).filter((d): d is string => !!d).sort()
  const from = mondayOf(all[0]!)
  const days = Math.max(daysBetween(from, all.at(-1)!) + 1, 14)
  return { from, days: Math.ceil(days / 7) * 7 }
})
const at = (day: string) => (daysBetween(range.value.from, day) / range.value.days) * 100
// Six labels fit on a phone.
const weeks = computed(() => { const step = Math.ceil(range.value.days / 7 / 6) * 7; return Array.from({ length: Math.ceil(range.value.days / step) }, (_, i) => addDays(range.value.from, i * step)) })
const bars = computed(() => dated.value.map((t) => {
  const start = t.startsOn ?? t.dueOn!
  const end = t.dueOn ?? t.startsOn!
  return { ...t, left: at(start), right: at(addDays(end, 1)), when: start === end ? formatDate(end) : `${formatDate(start)} to ${formatDate(end)}` }
}))
const arrows = computed(() => bars.value.flatMap((to, row) => to.waitsFor.flatMap((wanted) => {
  const other = bars.value.findIndex((b) => b.id === wanted)
  if (other < 0) return []
  const x1 = bars.value[other]!.right * 10
  const x2 = (to.milestone ? (to.left + to.right) / 2 : to.left) * 10
  const [y1, y2] = [other * HEIGHT + HEIGHT / 2, row * HEIGHT + HEIGHT / 2]
  const down = y2 > y1 ? -1 : 1
  // Straight in when there is room, otherwise around, just above or below the bar it points to.
  const path = x2 - x1 > 8 ? `M${x1} ${y1} H${x2 - 8} V${y2} H${x2}` : `M${x1} ${y1} H${x1 + 5} V${y2 + (down * HEIGHT) / 2} H${x2 - 8} V${y2} H${x2}`
  return [{ key: `${wanted} ${to.id}`, path }]
})))
const nameOf = (task: string) => data.value?.tasks.find((t) => t.id === task)?.name
const states: Record<string, string> = { TODO: 'To do', DOING: 'Doing', CHECKING: 'Checking', DONE: 'Done' }
const about = (t: Bar) => [t.late ? 'Late' : states[t.state], ...t.people].join(', ')
const look = (t: Bar) => (t.late ? 'bg-error/25 border-bad' : t.state === 'DONE' ? 'bg-success/25 border-success' : t.state === 'TODO' ? 'bg-raised border-(--ui-border-inverted)/40' : 'bg-brand/25 border-brand')
const pick = (option: { id: string } | null) => { if (option) void router.push(`/projects/timeline/${option.id}`) }
</script>

<template>
  <PageHeader :title="data ? data.name : 'Timeline'" :note="data ? 'Timeline' : 'When each task happens, and what it waits for.'" :back="id ? { to: `/r/projects.project/${id}`, title: 'Project' } : undefined">
    <UButton v-if="id && data && can('projects.task.create')" icon="i-lucide-plus" :to="newWith('projects.task', { projectId: id }, { projectId: data.name })">Add task</UButton>
  </PageHeader>
  <div class="mb-6 max-w-sm"><LinkInput id="timeline-project" :key="id ?? ''" :model-value="id" :label="data?.name" link-to="projects.project" name="Project" placeholder="Choose a project" @picked="pick" /></div>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="id && !data" class="h-72 rounded-xl" aria-label="Loading" />
  <UEmpty v-else-if="data && !data.tasks.length" icon="i-lucide-chart-gantt" title="No tasks yet" description="Add tasks with a start and a due date to see them here." />
  <template v-else-if="data">
    <section v-if="bars.length" class="panel text-sm" aria-label="Timeline">
      <div class="grid border-b border-line bg-raised/50 md:grid-cols-[16rem_minmax(0,1fr)]" aria-hidden="true">
        <span class="hidden px-4 py-2.5 font-medium text-quiet md:block">Task</span>
        <div class="relative mx-4 h-9 md:mx-0"><span v-for="w in weeks" :key="w" class="absolute top-2.5 pl-1 text-xs whitespace-nowrap text-quiet" :style="{ left: `${at(w)}%` }">{{ shortDay(w) }}</span></div>
      </div>
      <div class="relative">
        <!-- Lines behind all rows. On a phone the names stand above the bars, so the arrows are left out and said in words. -->
        <div class="pointer-events-none absolute inset-y-0 right-4 left-4 md:right-0 md:left-64" aria-hidden="true">
          <span v-for="w in weeks" :key="w" class="absolute inset-y-0 border-l border-line" :style="{ left: `${at(w)}%` }" />
          <span v-if="at(data.today) >= 0 && at(data.today) < 100" class="absolute inset-y-0 border-l-2 border-brand/50" :style="{ left: `${at(data.today) + 50 / range.days}%` }" />
          <svg class="absolute inset-x-0 top-0 hidden w-full text-quiet md:block" :height="bars.length * HEIGHT" :viewBox="`0 0 1000 ${bars.length * HEIGHT}`" preserveAspectRatio="none" fill="none" stroke="currentColor" stroke-width="1.25"><path v-for="a in arrows" :key="a.key" :d="a.path" vector-effect="non-scaling-stroke" /></svg>
        </div>
        <ul>
          <li v-for="b in bars" :key="b.id" class="relative px-4 py-2.5 md:grid md:grid-cols-[16rem_minmax(0,1fr)] md:items-center md:p-0" :style="{ '--row': `${HEIGHT}px` }">
            <div class="relative w-fit max-w-full min-w-0 bg-panel md:h-(--row) md:w-auto md:border-r md:border-line md:px-4 md:py-1" :style="{ paddingLeft: b.depth ? `${1 + b.depth}rem` : undefined }">
              <RouterLink :to="`/r/projects.task/${b.id}`" class="block truncate font-medium hover:underline" :title="b.name">{{ b.name }}</RouterLink>
              <p class="truncate text-xs text-quiet"><span :class="b.late && 'text-bad'">{{ about(b) }}</span><span :class="b.waitsFor.length ? 'md:sr-only' : 'hidden'">, after {{ b.waitsFor.map(nameOf).join(', ') }}</span></p>
            </div>
            <div class="relative h-6 md:h-full">
              <span v-if="b.milestone" class="absolute top-1/2 size-3.5 -translate-1/2 rotate-45 rounded-[3px] border" :class="look(b)" :style="{ left: `${(b.left + b.right) / 2}%` }" :title="b.when"><span class="sr-only">Milestone, {{ b.when }}</span></span>
              <span v-else class="absolute top-1/2 h-4 min-w-1.5 -translate-y-1/2 rounded border" :class="look(b)" :style="{ left: `${b.left}%`, width: `${b.right - b.left}%` }" :title="b.when"><span class="sr-only">{{ b.when }}</span></span>
            </div>
          </li>
        </ul>
      </div>
      <p class="flex flex-wrap gap-x-4 gap-y-1 border-t border-line px-4 py-3 text-xs text-quiet"><span v-for="[title, colour] in [['To do', look({ state: 'TODO' } as Bar)], ['Doing', look({ state: 'DOING' } as Bar)], ['Done', look({ state: 'DONE' } as Bar)], ['Late', look({ late: true } as Bar)]]" :key="title" class="inline-flex items-center gap-1.5"><span class="h-3 w-5 rounded border" :class="colour" />{{ title }}</span><span class="inline-flex items-center gap-1.5"><span class="mx-1 size-2.5 rotate-45 rounded-[2px] border border-(--ui-border-inverted)/40 bg-raised" />Milestone</span></p>
    </section>
    <section v-if="undated.length" class="panel mt-6 p-4 text-sm" aria-label="Without dates"><h2 class="mb-2 font-semibold">Without dates</h2><ul class="space-y-1.5"><li v-for="t in undated" :key="t.id"><RouterLink :to="`/r/projects.task/${t.id}`" class="link">{{ t.name }}</RouterLink> <span class="text-quiet">{{ about(t) }}</span></li></ul></section>
    <p v-if="data.total > data.tasks.length" class="mt-4 text-sm text-quiet">These are the first {{ data.tasks.length }} of {{ formatNumber(data.total) }} tasks.</p>
  </template>
</template>

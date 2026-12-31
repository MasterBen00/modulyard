<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, Problem, put } from '../../core/api'
import { formatDate, formatNumber, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt, toast } from '../../core/ui/toast'
import { addDays, mondayOf, readHours, shortDay } from './days'
import TimerCard from './TimerCard.vue'

interface Cell { date: string; hours: string | null; id: string | null; state: string | null; open: boolean }
interface Line { project: string; projectName: string; task: string | null; taskName: string | null; notBillable: boolean; days: Cell[] }
interface Week { from: string; today: string; lines: Line[]; before: Line[] }

const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const from = computed(() => mondayOf(typeof route.query.week === 'string' && /^\d{4}-\d\d-\d\d$/.test(route.query.week) ? route.query.week : today()))
const { data, error } = useQuery({ queryKey: computed(() => ['list', 'week', from.value]), queryFn: () => get<Week>(`/api/projects/week?from=${from.value}`) })
const days = computed(() => Array.from({ length: 7 }, (_, i) => addDays(from.value, i)))
// A phone shows one day at a time; a wide screen all seven.
const day = ref(0)
watch(from, () => { day.value = Math.max(days.value.indexOf(today()), 0) }, { immediate: true })
const go = (weeks: number) => router.push({ query: { week: addDays(from.value, weeks * 7) } })

const added = ref<Line[]>([])
watch(from, () => { added.value = [] })
const key = (l: Line) => `${l.project} ${l.task} ${l.notBillable}`
const empty = (l: Omit<Line, 'days'>): Line => ({ ...l, days: days.value.map((date) => ({ date, hours: null, id: null, state: null, open: true })) })
const lines = computed(() => {
  const stored = data.value?.lines ?? []
  return [...stored, ...added.value.filter((a) => !stored.some((s) => key(s) === key(a)))]
})
const add = (l: Omit<Line, 'days'>) => { if (!lines.value.some((other) => key(other) === key(l as Line))) added.value.push(empty(l)) }
const copy = () => data.value?.before.forEach(add)

const project = ref<{ id: string; label: string } | null>(null)
const task = ref<{ id: string; label: string } | null>(null)
const notBillable = ref(false)
const addKey = ref(0)
function addLine() {
  if (!project.value) return
  add({ project: project.value.id, projectName: project.value.label, task: task.value?.id ?? null, taskName: task.value?.label ?? null, notBillable: notBillable.value })
  project.value = task.value = null
  notBillable.value = false
  addKey.value++
}

const saving = ref(0)
async function save(line: Line, cell: Cell, input: HTMLInputElement) {
  const hours = readHours(input.value)
  if (hours === null) { toast('Type hours like 1.5 or 1:30.', true); input.value = cell.hours ?? ''; return }
  if (Number(hours) === Number(cell.hours ?? 0)) return
  // A cleared day would take the last entry of a line away, so the line stays until the person leaves.
  if (!added.value.some((a) => key(a) === key(line))) added.value.push(empty(line))
  saving.value++
  await put('/api/projects/week', { date: cell.date, project: line.project, task: line.task, notBillable: line.notBillable, hours }).catch((e: Error) => {
    toast((e instanceof Problem && Object.values(e.fields)[0]) || e.message, true)
    input.value = cell.hours ?? ''
  })
  await client.invalidateQueries({ queryKey: ['list'] })
  saving.value--
}
const total = (cells: Cell[]) => cells.reduce((sum, c) => sum + Number(c.hours ?? 0), 0)
const dayTotal = (i: number) => total(lines.value.map((l) => l.days[i]!))
const toSend = computed(() => lines.value.some((l) => l.days.some((c) => c.state === 'DRAFT')))
async function send() {
  if (await attempt(() => post('/api/projects/week/send', { from: from.value }), 'Sent for approval')) await client.invalidateQueries({ queryKey: ['list'] })
}
const states: Record<string, { title: string; icon: string }> = { SENT: { title: 'Waiting for approval', icon: 'i-lucide-hourglass' }, APPROVED: { title: 'Approved', icon: 'i-lucide-check' }, DRAFT: { title: 'More than one entry', icon: 'i-lucide-layers' } }
const show = (hours: number) => (hours ? formatNumber(Math.round(hours * 100) / 100) : '')
const listOf = (cell: Cell) => (cell.id ? `/r/projects.time/${cell.id}` : '/r/projects.time')
</script>

<template>
  <PageHeader title="My week" :note="`${formatDate(days[0])} to ${formatDate(days[6])}`">
    <div class="flex gap-1.5"><UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Week before" @click="go(-1)" /><UButton color="neutral" variant="outline" :disabled="from === mondayOf(today())" @click="router.push({ query: {} })">This week</UButton><UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Week after" @click="go(1)" /></div>
    <UButton icon="i-lucide-send" :disabled="!toSend || saving > 0" @click="send">Send for approval</UButton>
  </PageHeader>
  <TimerCard />
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-64 rounded-xl" aria-label="Loading" />
  <section v-else class="panel" aria-label="Hours of the week">
    <div class="flex border-b border-line lg:hidden" role="tablist" aria-label="Day">
      <button v-for="(d, i) in days" :key="d" type="button" role="tab" :aria-selected="day === i" class="-mb-px flex-1 border-b-2 py-2 text-center text-xs" :class="day === i ? 'border-brand font-medium text-brand' : 'border-transparent text-quiet'" @click="day = i"><span class="block">{{ shortDay(d, { weekday: 'short' }) }}</span><span class="block text-sm" :class="d === today() && 'font-semibold underline underline-offset-4'">{{ Number(d.slice(8)) }}</span><span class="block min-h-4 tabular-nums">{{ show(dayTotal(i)) }}</span></button>
    </div>
    <table class="table lg:table-fixed">
      <thead class="hidden lg:table-header-group"><tr><th scope="col" class="w-auto">Work</th><th v-for="d in days" :key="d" scope="col" class="w-20 px-1.5! text-center" :class="d === today() && 'text-brand'">{{ shortDay(d, { weekday: 'short', day: 'numeric' }) }}</th><th scope="col" class="w-20 text-right">Total</th></tr></thead>
      <tbody>
        <tr v-for="line in lines" :key="key(line)">
          <th scope="row" class="font-normal! whitespace-normal!"><RouterLink :to="`/r/projects.project/${line.project}`" class="inline-block py-0.5 font-medium break-words hover:underline">{{ line.projectName }}</RouterLink><span class="block break-words text-quiet"><RouterLink v-if="line.task" :to="`/r/projects.task/${line.task}`" class="inline-block py-0.5 hover:underline">{{ line.taskName }}</RouterLink><template v-if="line.notBillable">{{ line.task ? ', not' : 'Not' }} billable</template></span></th>
          <td v-for="(cell, i) in line.days" :key="cell.date" class="px-1.5! max-lg:w-36 max-lg:pr-4!" :class="i !== day && 'max-lg:hidden'">
            <input v-if="cell.open" class="input px-2! text-right tabular-nums" inputmode="decimal" :value="cell.hours ? formatNumber(cell.hours) : ''" :disabled="cell.date > data.today" :aria-label="`${line.projectName}${line.taskName ? `, ${line.taskName}` : ''}, ${formatDate(cell.date)}`" @change="save(line, cell, $event.target as HTMLInputElement)" @keydown.enter="($event.target as HTMLInputElement).blur()" />
            <RouterLink v-else :to="listOf(cell)" class="flex min-h-9 items-center justify-end gap-1 rounded-lg px-2 tabular-nums hover:bg-raised" :title="states[cell.state!]!.title"><UIcon :name="states[cell.state!]!.icon" class="size-3.5 text-quiet" /><span class="sr-only">{{ states[cell.state!]!.title }}</span>{{ formatNumber(cell.hours) }}</RouterLink>
          </td>
          <td class="hidden text-right font-medium tabular-nums lg:table-cell">{{ show(total(line.days)) }}</td>
        </tr>
        <tr v-if="!lines.length"><td colspan="9" class="py-8! text-center text-quiet">No time in this week yet. Choose a project below<template v-if="data.before.length">, or start with the lines of last week</template>.</td></tr>
      </tbody>
      <tfoot v-if="lines.length" class="hidden border-t border-line lg:table-footer-group"><tr><th scope="row" class="font-medium">Total</th><td v-for="(d, i) in days" :key="d" class="px-3.5! text-right font-medium tabular-nums">{{ show(dayTotal(i)) }}</td><td class="text-right font-semibold tabular-nums">{{ show(total(lines.flatMap((l) => l.days))) }}</td></tr></tfoot>
    </table>
    <form class="flex flex-wrap items-center gap-3 border-t border-line p-4" aria-label="Add a line" @submit.prevent="addLine">
      <div class="w-full sm:w-56"><LinkInput id="line-project" :key="`p${addKey}`" :model-value="project?.id ?? null" link-to="projects.project" name="Project" placeholder="Project" @picked="project = $event; task = null" /></div>
      <div class="w-full sm:w-56"><LinkInput id="line-task" :key="`t${addKey} ${project?.id}`" :model-value="task?.id ?? null" link-to="projects.task" :where="project ? `projectId=${project.id}` : null" name="Task" placeholder="Task, if any" :disabled="!project" @picked="task = $event" /></div>
      <label class="flex items-center gap-2 text-sm"><input v-model="notBillable" type="checkbox" />Not billable</label>
      <UButton type="submit" color="neutral" variant="outline" icon="i-lucide-plus" :disabled="!project">Add line</UButton>
      <UButton v-if="data.before.length" color="neutral" variant="ghost" icon="i-lucide-copy" @click="copy">Lines of last week</UButton>
    </form>
  </section>
</template>

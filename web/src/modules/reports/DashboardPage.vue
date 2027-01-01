<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { post, put, remove } from '../../core/api'
import { formatMoment } from '../../core/format'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import PeriodPicker, { type Days } from './PeriodPicker.vue'
import { dashboardsQuery, figuresQuery, reportsQuery, savedQuery, type Dashboard, type Widget } from './reports'
import WidgetCard from './WidgetCard.vue'

const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const { data, error } = useQuery(dashboardsQuery)
const board = computed(() => data.value?.find((d) => d.key === route.params.key) ?? (route.params.key ? undefined : data.value?.[0]))
// The period is in the address, so a dashboard can be shared as it is seen.
const days = computed<Days>({
  get: () => ({ preset: (route.query.preset as string) || 'THIS_MONTH', from: (route.query.from as string) || null, to: (route.query.to as string) || null }),
  set: (d) => router.replace({ query: { preset: d.preset, ...(d.preset === 'CUSTOM' ? { from: d.from ?? undefined, to: d.to ?? undefined } : {}) } }),
})

// ---- changing it
const draft = ref<{ name: string; shared: boolean; widgets: (Widget & { id: number })[] } | null>(null)
let count = 0
const widgets = computed(() => draft.value?.widgets ?? board.value?.widgets.map((w, i) => ({ ...w, id: -i - 1 })) ?? [])
/** For parts with the same title: how many of the same kind come before. */
const titleKey = (w: Widget) => w.title || `${w.figure} ${w.report} ${w.answers.by}`
const twins = computed(() => widgets.value.map((w, i) => {
  const same = widgets.value.filter((x) => titleKey(x) === titleKey(w))
  return same.length > 1 ? widgets.value.slice(0, i).filter((x) => x.kind === w.kind && same.includes(x)).length : undefined
}))
const start = (name: string, from: Widget[], shared: boolean) => (draft.value = { name, shared, widgets: from.map((w) => ({ ...w, id: ++count })) })
watch(() => route.params.key, () => (draft.value = null))
const creating = ref(false)
const edit = () => { creating.value = false; start(board.value!.name, board.value!.widgets, board.value!.shared) }
const copy = () => { creating.value = true; start(`My ${board.value!.name.toLowerCase()}`, board.value!.widgets, false) }
const fresh = () => { creating.value = true; start('My dashboard', [], false) }
async function save() {
  const { name, shared, widgets } = draft.value!
  const body = { name, shared, widgets: widgets.map(({ id: _, ...w }) => w), version: board.value?.version ?? 0 }
  await attempt(async () => {
    const made = creating.value ? await post<Dashboard>('/api/dashboards', body) : await put<Dashboard>(`/api/dashboards/${board.value!.key}`, body)
    await client.invalidateQueries({ queryKey: ['dashboards'] })
    draft.value = null
    await router.push(`/dashboards/${made.key}`)
  }, 'Dashboard saved')
}
const asking = ref(false)
const drop = () => attempt(async () => {
  await remove(`/api/dashboards/${board.value!.key}`)
  asking.value = false
  await client.invalidateQueries({ queryKey: ['dashboards'] })
  await router.push('/dashboards')
}, 'Dashboard removed')

const move = (id: number, by: number) => {
  const list = draft.value!.widgets
  const at = list.findIndex((w) => w.id === id)
  const to = Math.min(list.length - 1, Math.max(0, at + by))
  list.splice(to, 0, ...list.splice(at, 1))
}
const dragged = ref<number | null>(null)
function over(id: number) {
  if (dragged.value === null || dragged.value === id) return
  const list = draft.value!.widgets
  const [a, b] = [list.findIndex((w) => w.id === dragged.value), list.findIndex((w) => w.id === id)]
  list.splice(b, 0, ...list.splice(a, 1))
}
const grid = ref<HTMLElement>()
/** Follows the corner while it is pulled, in whole columns and rows. */
function resize(event: PointerEvent, w: Widget) {
  const [x, y, width, height] = [event.clientX, event.clientY, w.width, w.height]
  const target = event.currentTarget as HTMLElement
  target.setPointerCapture(event.pointerId)
  const pull = (e: PointerEvent) => {
    w.width = Math.min(4, Math.max(1, width + Math.round((e.clientX - x) / (grid.value!.clientWidth / 4))))
    w.height = Math.min(3, Math.max(1, height + Math.round((e.clientY - y) / 160)))
  }
  target.addEventListener('pointermove', pull)
  target.addEventListener('pointerup', () => target.removeEventListener('pointermove', pull), { once: true })
}
const sizeKey = (event: KeyboardEvent, w: Widget) => {
  const by = { ArrowRight: [1, 0], ArrowLeft: [-1, 0], ArrowDown: [0, 1], ArrowUp: [0, -1] }[event.key]
  if (!by) return
  event.preventDefault()
  w.width = Math.min(4, Math.max(1, w.width + by[0]!))
  w.height = Math.min(3, Math.max(1, w.height + by[1]!))
}

// ---- adding a part
const adding = ref(false)
const figures = useQuery({ ...figuresQuery, enabled: adding })
const reports = useQuery({ ...reportsQuery, enabled: adding })
const own = useQuery({ ...savedQuery, enabled: adding })
const kind = ref<'NUMBER' | 'LINE' | 'COLUMNS' | 'TARGET' | 'TABLE' | 'BARS' | 'FUNNEL' | 'SHADES' | 'FLOW' | 'MAP'>('NUMBER')
const kinds = [['NUMBER', 'A number', 'i-lucide-hash'], ['LINE', 'A line over time', 'i-lucide-chart-line'], ['COLUMNS', 'Bars over time', 'i-lucide-chart-column'], ['TARGET', 'Progress to a target', 'i-lucide-target'], ['BARS', 'Bars from a report', 'i-lucide-chart-bar'], ['FUNNEL', 'Steps from a report', 'i-lucide-filter'], ['SHADES', 'Shaded table from a report', 'i-lucide-grid-3x3'], ['FLOW', 'Flow from a report', 'i-lucide-git-merge'], ['MAP', 'World map from a report', 'i-lucide-map'], ['TABLE', 'A report', 'i-lucide-table']] as const
const subject = ref('')
const ofReport = computed(() => ['TABLE', 'BARS', 'FUNNEL', 'SHADES', 'FLOW', 'MAP'].includes(kind.value))
watch(ofReport, () => (subject.value = ''))
function add() {
  const small = kind.value === 'NUMBER' || kind.value === 'TARGET'
  draft.value!.widgets.push({ id: ++count, kind: ofReport.value ? 'REPORT' : small ? (kind.value as 'NUMBER') : 'TREND', title: null, figure: ofReport.value ? null : subject.value, report: ofReport.value ? subject.value : null, answers: {}, look: small ? null : kind.value === 'LINE' ? 'LINE' : kind.value === 'NUMBER' || kind.value === 'TARGET' || kind.value === 'BARS' || kind.value === 'COLUMNS' ? 'BAR' : kind.value, width: small ? 1 : kind.value === 'FLOW' || kind.value === 'MAP' ? 3 : 2, height: small ? 1 : kind.value === 'FLOW' || kind.value === 'MAP' ? 3 : 2 })
  adding.value = false
  subject.value = ''
}
// ---- a screen on the wall
const wall = ref<HTMLElement>()
const onWall = ref(false)
const clock = ref('')
let timer = 0
let awake: { release: () => Promise<void> } | null = null
const tick = () => { clock.value = formatMoment(new Date().toISOString()) }
async function showOnWall() {
  await attempt(() => wall.value!.requestFullscreen())
  if (!document.fullscreenElement) return
  onWall.value = true
  tick()
  let minutes = 0
  timer = window.setInterval(() => {
    tick()
    // New figures every five minutes.
    if (++minutes % 5 === 0) void client.refetchQueries({ type: 'active' })
  }, 60_000)
  // Not every browser can keep the screen on.
  awake = await navigator.wakeLock?.request('screen').catch(() => null) ?? null
}
function offWall() {
  if (document.fullscreenElement) return
  onWall.value = false
  clearInterval(timer)
  void awake?.release()
  awake = null
}
document.addEventListener('fullscreenchange', offWall)
onBeforeUnmount(() => { document.removeEventListener('fullscreenchange', offWall); clearInterval(timer); void awake?.release() })
const canWall = document.fullscreenEnabled
const wide = ['', 'col-span-1', 'col-span-2', 'col-span-2 lg:col-span-3', 'col-span-2 lg:col-span-4']
const tall = ['', 'min-h-34', 'h-80', 'h-124']
</script>

<template>
  <PageHeader :title="draft ? (creating ? 'New dashboard' : 'Change dashboard') : board?.name ?? 'Dashboards'">
    <template v-if="draft"><UButton color="neutral" variant="ghost" @click="draft = null">Cancel</UButton><UButton icon="i-lucide-check" @click="save">Save dashboard</UButton></template>
    <template v-else>
      <select v-if="data && data.length > 1" class="input w-auto max-w-56" aria-label="Dashboard" :value="board?.key" @change="router.push({ path: `/dashboards/${($event.target as HTMLSelectElement).value}`, query: route.query })">
        <option v-for="d in data" :key="d.key" :value="d.key">{{ d.name }}{{ d.ready || d.mine ? '' : ` (${d.owner})` }}</option>
      </select>
      <PeriodPicker v-if="board" v-model="days" />
      <UButton v-if="board && canWall" class="max-sm:hidden" color="neutral" variant="outline" icon="i-lucide-monitor" title="Fill the whole screen and keep the figures fresh" @click="showOnWall">Wall screen</UButton>
      <UButton v-if="board?.mine" color="neutral" variant="outline" icon="i-lucide-pencil" @click="edit">Change</UButton>
      <UButton v-else-if="board" color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Make my own</UButton>
      <UDropdownMenu :items="[[{ label: 'New dashboard', icon: 'i-lucide-plus', onSelect: fresh }], board?.mine ? [{ label: 'Copy this one', icon: 'i-lucide-copy', onSelect: copy }, { label: 'Remove', icon: 'i-lucide-trash-2', onSelect: () => { asking = true } }] : []]" :content="{ align: 'end' }"><UButton color="neutral" variant="outline" icon="i-lucide-ellipsis" aria-label="More" /></UDropdownMenu>
    </template>
  </PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-72 w-full rounded-xl" />
  <UEmpty v-else-if="!board && !draft" icon="i-lucide-layout-dashboard" :title="route.params.key ? 'This dashboard is gone' : 'No dashboards yet'" :description="route.params.key ? 'It was removed, or it is not shared with you.' : 'Your role does not include any figures. You can still make a dashboard from reports of your own.'" class="max-w-3xl"><template #actions><UButton icon="i-lucide-plus" @click="fresh">New dashboard</UButton></template></UEmpty>
  <template v-else>
    <div v-if="draft" class="panel mb-4 flex flex-wrap items-end gap-4 p-4">
      <FormField v-slot="f" label="Name" class="w-full sm:w-72"><input :id="f.id" v-model="draft.name" class="input" maxlength="80" /></FormField>
      <label v-if="can('reports.share')" class="flex min-h-9 items-center gap-2 text-sm"><input v-model="draft.shared" type="checkbox" />Share with everyone here</label>
      <UButton color="neutral" variant="outline" icon="i-lucide-plus" @click="adding = true">Add a part</UButton>
      <p class="basis-full text-sm text-quiet">Drag a part to move it, and pull its lower right corner to change its size. Its buttons do the same.</p>
    </div>
    <div ref="wall" :class="onWall && 'overflow-y-auto bg-page p-8'">
    <div v-if="onWall" class="mb-6 flex items-baseline justify-between gap-4"><h1 class="text-3xl font-semibold">{{ board?.name }}</h1><p class="text-xl text-quiet tabular-nums">{{ clock }}</p></div>
    <div ref="grid" class="grid grid-cols-2 gap-3 sm:gap-4 lg:grid-cols-4">
      <div v-for="(w, i) in widgets" :key="w.id" class="relative min-w-0" :class="[wide[w.width], tall[w.height], draft && 'cursor-grab rounded-xl outline-2 outline-offset-2 outline-transparent hover:outline-brand/40', dragged === w.id && 'opacity-50']" :draggable="!!draft" @dragstart="dragged = w.id" @dragenter.prevent="over(w.id)" @dragover.prevent @dragend="dragged = null">
        <WidgetCard :widget="w" :days :twin="twins[i]" :class="draft && 'pointer-events-none'" />
        <template v-if="draft">
          <div class="absolute top-2 right-2 flex rounded-lg border border-line bg-panel shadow-sm">
            <UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-arrow-left" aria-label="Move earlier" @click="move(w.id, -1)" /><UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-arrow-right" aria-label="Move later" @click="move(w.id, 1)" /><UButton size="xs" color="error" variant="ghost" icon="i-lucide-x" aria-label="Remove this part" @click="draft.widgets.splice(draft.widgets.indexOf(w), 1)" />
          </div>
          <button type="button" class="absolute right-1 bottom-1 grid size-7 cursor-nwse-resize touch-none place-items-center rounded-md bg-panel text-quiet hover:text-ink" :aria-label="`Size: ${w.width} wide, ${w.height} high. Use the arrow keys.`" draggable="true" @dragstart.prevent.stop @pointerdown="resize($event, w)" @keydown="sizeKey($event, w)"><UIcon name="i-lucide-move-diagonal-2" class="size-4" /></button>
        </template>
      </div>
    </div>
    </div>
    <p v-if="draft && !draft.widgets.length" class="rounded-xl border border-dashed border-edge p-10 text-center text-sm text-quiet">Nothing here yet. Add the first part.</p>
  </template>
  <ModalDialog v-if="adding" title="Add a part" @close="adding = false">
    <form class="space-y-4" @submit.prevent="add">
      <fieldset><legend class="mb-1.5 text-sm font-medium">What should it show?</legend>
        <div class="grid grid-cols-2 gap-2"><label v-for="[key, title, icon] in kinds" :key="key" class="flex cursor-pointer items-center gap-2 rounded-lg border border-line p-2.5 text-sm has-checked:border-brand has-checked:bg-brand/6 has-focus-visible:outline-2 has-focus-visible:outline-brand"><input v-model="kind" type="radio" class="sr-only" :value="key" /><UIcon :name="icon" class="size-4 shrink-0 text-quiet" />{{ title }}</label></div>
      </fieldset>
      <FormField v-slot="f" :label="ofReport ? 'Report' : 'Figure'" required :help="ofReport ? undefined : figures.data.value?.find((x) => x.key === subject)?.about">
        <select :id="f.id" v-model="subject" class="input" required><option value="" disabled>Choose…</option>
          <template v-if="ofReport"><optgroup v-if="own.data.value?.length" label="Built here"><option v-for="r in own.data.value" :key="r.id" :value="r.id">{{ r.name }}</option></optgroup><optgroup label="Ready-made"><option v-for="r in (reports.data.value ?? []).filter((x) => !x.questions.some((q) => q.required))" :key="r.key" :value="r.key">{{ r.title }}</option></optgroup></template>
          <option v-for="x in ofReport ? [] : figures.data.value" :key="x.key" :value="x.key">{{ x.title }}</option>
        </select>
      </FormField>
      <UButton type="submit" icon="i-lucide-plus" :disabled="!subject">Add</UButton>
    </form>
  </ModalDialog>
  <ModalDialog v-if="asking" :title="`Remove ${board?.name}?`" @close="asking = false">
    <p class="mb-4 text-sm">The dashboard is gone for everyone. The reports and figures in it stay.</p>
    <div class="flex gap-2"><UButton color="error" @click="drop">Remove dashboard</UButton><UButton color="neutral" variant="ghost" @click="asking = false">Keep it</UButton></div>
  </ModalDialog>
</template>

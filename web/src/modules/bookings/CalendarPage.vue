<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, Problem } from '../../core/api'
import { today } from '../../core/format'
import type { One } from '../../core/records/types'
import { can, company } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import StaffCalendarDialog from './StaffCalendarDialog.vue'
import { toast } from '../../core/ui/toast'
import BlockDialog from './BlockDialog.vue'
import BookDialog from './BookDialog.vue'
import VisitDialog from './VisitDialog.vue'
import CancelDialog from './CancelDialog.vue'
import MoveDialog, { type Moving } from './MoveDialog.vue'
import { addDays, clock, dayText, hoursShown, isDay, longDay, mondayOf, nowIn, useRefresh, zoneName, type Block, type Desk, type DeskResource } from './times'

/** The front desk: a day with a column for everyone and everything, or a week of one of them. */
interface Column { key: string; title: string; about: string; resource: DeskResource; date: string; open: { from: number; to: number }[]; off: string | null; blocks: Block[] }
const route = useRoute()
const router = useRouter()
const refresh = useRefresh()
const day = computed(() => (isDay(route.query.day) ? route.query.day : today()))
const week = computed(() => route.query.view === 'week')
const kind = computed(() => (route.query.kind as string | undefined) ?? '')
/** People and rooms without a branch belong to all of them. */
const branch = computed(() => (data.value?.branches.some((b) => b.id === route.query.branch) ? (route.query.branch as string) : ''))
const go = (query: Record<string, string | undefined>) => router.replace({ query: { ...route.query, ...query } })
const from = computed(() => (week.value ? mondayOf(day.value) : day.value))
const { data, error } = useQuery({ queryKey: computed(() => ['bookings', 'calendar', from.value, week.value]), queryFn: () => get<Desk>(`/api/bookings/calendar?from=${from.value}&days=${week.value ? 7 : 1}`), placeholderData: keepPreviousData, refetchInterval: 60_000 })

const kinds = { PERSON: 'People', ROOM: 'Rooms', THING: 'Equipment' }
const listed = computed(() => (data.value?.resources ?? []).filter((r) => (!kind.value || r.kind === kind.value) && (!branch.value || !r.branch || r.branch === branch.value)))
const who = computed(() => data.value?.resources.find((r) => r.id === route.query.who) ?? data.value?.resources[0])
const columns = computed<Column[]>(() => {
  const shown = week.value ? (who.value ? [who.value] : []) : listed.value
  return shown.flatMap((resource) => resource.days.map((d) => ({
    key: `${resource.id} ${d.date}`, resource, date: d.date, open: d.open, off: d.off, blocks: data.value!.blocks.filter((b) => b.resource === resource.id && b.date === d.date),
    title: week.value ? dayText(d.date, { weekday: 'short', day: 'numeric' }) : resource.name, about: week.value ? '' : resource.zone === company.value?.timeZone ? '' : `${zoneName(resource.zone)} time`,
  })))
})
// A phone shows one column at a time.
const column = ref(0)
watch([week, day, () => columns.value.length], () => { column.value = week.value ? Math.max(columns.value.findIndex((c) => c.date === day.value), 0) : Math.min(column.value, Math.max(columns.value.length - 1, 0)) }, { immediate: true })
const hours = computed(() => hoursShown(columns.value.flatMap((c) => [...c.open, ...c.blocks.map((b) => ({ from: Math.max(b.from - b.prepare, 0), to: Math.min(b.to + b.clean, 1440) }))])))
const marks = computed(() => Array.from({ length: (hours.value.to - hours.value.from) / 60 }, (_, i) => hours.value.from + i * 60))
const size = 72 / 60
const place = (start: number, end: number) => ({ top: `${(start - hours.value.from) * size}px`, height: `${(end - start) * size}px` })

const tick = ref(0)
const timer = setInterval(() => tick.value++, 30_000)
onBeforeUnmount(() => clearInterval(timer))
const nowAt = (c: Column) => { void tick.value; const now = nowIn(c.resource.zone); return now.day === c.date && now.minute >= hours.value.from && now.minute < hours.value.to ? now.minute : null }

const minuteAt = (event: MouseEvent, grabbed = 0) => {
  const box = (event.currentTarget as HTMLElement).getBoundingClientRect()
  const minute = hours.value.from + (event.clientY - box.top) / size - grabbed
  return Math.min(Math.max(grabbed ? Math.round(minute / 15) * 15 : Math.floor(minute / 15) * 15, 0), 1425)
}
const visiting = ref(false)
const booking = ref<{ walkIn?: boolean; date: string; time?: string; resource?: string } | null>(null)
const mayBook = computed(() => can('bookings.booking.create'))
const subscribe = ref(false)
function free(c: Column, event: MouseEvent) {
  if (mayBook.value && event.target === event.currentTarget) booking.value = { date: c.date, time: clock(minuteAt(event)), resource: c.resource.id }
}

const chosen = ref<Block | null>(null)
const cancelling = ref<Block | null>(null)
const moving = ref<Moving | null>(null)
const dragged = ref<{ block: Block; grabbed: number } | null>(null)
const over = ref<{ key: string; minute: number } | null>(null)
function drag(block: Block, event: DragEvent) {
  dragged.value = { block, grabbed: Math.max((event.clientY - (event.currentTarget as HTMLElement).getBoundingClientRect().top) / size, 0.01) }
  event.dataTransfer!.effectAllowed = 'move'
}
async function startMove(block: Block, to: { date: string; time: string; resource: string }, problem?: string) {
  const type = block.kind === 'SESSION' ? 'session' : 'booking'
  const { record } = await get<One>(`/api/records/bookings.${type}/${block.id}`)
  moving.value = { type, id: record.id, version: record.version, title: block.title, service: record.values.serviceId as string, minutes: Number(record.values.minutes), from: block.resource, problem, ...to }
}
async function drop(c: Column, event: DragEvent) {
  const held = dragged.value
  dragged.value = over.value = null
  if (!held) return
  const { block } = held
  const time = clock(minuteAt(event, held.grabbed))
  if (c.date === block.date && c.resource.id === block.resource && time === clock(block.from)) return
  try {
    await post(`/api/bookings/${block.kind === 'SESSION' ? 'session' : 'booking'}/${block.id}/move`, { version: block.version, date: c.date, time, fromResource: block.resource, toResource: c.resource.id === block.resource ? null : c.resource.id })
    toast(`${block.title} is at ${time} now`)
  } catch (problem) {
    // The place is not free: say why and let them choose again.
    if (problem instanceof Problem && Object.keys(problem.fields).length) await startMove(block, { date: c.date, time, resource: c.resource.id }, Object.values(problem.fields)[0])
    else toast(problem instanceof Error ? problem.message : 'Something went wrong.', true)
  }
  await refresh()
}
const moveChosen = () => { const b = chosen.value!; chosen.value = null; void startMove(b, { date: b.date, time: clock(b.from), resource: b.resource }).catch((e: Error) => toast(e.message, true)) }
const cancelChosen = () => { cancelling.value = chosen.value; chosen.value = null }

const looks: Record<string, string> = {
  BOOKED: 'border-brand bg-[color-mix(in_oklab,var(--ui-primary)_14%,var(--panel))]', ARRIVED: 'border-success bg-[color-mix(in_oklab,var(--ui-success)_16%,var(--panel))]', DONE: 'border-edge bg-raised text-quiet',
  NO_SHOW: 'border-bad bg-[color-mix(in_oklab,var(--ui-error)_12%,var(--panel))]', PLANNED: 'border-warning bg-[color-mix(in_oklab,var(--ui-warning)_16%,var(--panel))]',
}
const look = (b: Block) => looks[b.state ?? ''] ?? 'border-edge border-dashed bg-raised text-quiet'
const states: Record<string, string> = { ARRIVED: 'i-lucide-user-check', DONE: 'i-lucide-check', NO_SHOW: 'i-lucide-user-x' }
const says = (b: Block) => [b.title, b.about, `${clock(b.from)} to ${clock(b.to)}`].filter(Boolean).join(', ')
const heading = computed(() => (week.value ? `${dayText(from.value, { day: 'numeric', month: 'long' })} to ${dayText(addDays(from.value, 6), { day: 'numeric', month: 'long', year: 'numeric' })}` : `${longDay(day.value)} ${day.value.slice(0, 4)}`))
const step = computed(() => (week.value ? 7 : 1))
</script>

<template>
  <PageHeader title="Front desk" :note="heading">
    <UButton color="neutral" variant="outline" icon="i-lucide-calendar-arrow-down" @click="subscribe = true">Subscribe to my bookings</UButton>
    <template v-if="mayBook"><UButton color="neutral" variant="outline" icon="i-lucide-footprints" @click="booking = { walkIn: true, date: today() }">Walk-in</UButton><UButton color="neutral" variant="outline" icon="i-lucide-list-plus" @click="visiting = true">Several services</UButton><UButton icon="i-lucide-plus" @click="booking = { date: day }">New booking</UButton></template>
  </PageHeader>
  <StaffCalendarDialog v-if="subscribe" @close="subscribe = false" />
  <div class="mb-4 flex flex-wrap items-center gap-2">
    <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" :aria-label="week ? 'Week before' : 'Day before'" @click="go({ day: addDays(day, -step) })" />
    <UButton color="neutral" variant="outline" :disabled="day === today()" @click="go({ day: undefined })">Today</UButton>
    <UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" :aria-label="week ? 'Week after' : 'Day after'" @click="go({ day: addDays(day, step) })" />
    <input class="input w-38" type="date" aria-label="Day" :value="day" @change="isDay(($event.target as HTMLInputElement).value) && go({ day: ($event.target as HTMLInputElement).value })" />
    <select class="input w-auto sm:ml-auto" aria-label="Show" :value="week ? 'week' : 'day'" @change="go({ view: ($event.target as HTMLSelectElement).value === 'week' ? 'week' : undefined })"><option value="day">Day</option><option value="week">Week</option></select>
    <select v-if="week && who" class="input w-auto max-w-56" aria-label="Whose week" :value="who.id" @change="go({ who: ($event.target as HTMLSelectElement).value })"><option v-for="r in data?.resources" :key="r.id" :value="r.id">{{ r.name }}</option></select>
    <select v-if="!week && (data?.branches.length ?? 0) > 1" class="input w-auto max-w-56" aria-label="Branch" :value="branch" @change="go({ branch: ($event.target as HTMLSelectElement).value || undefined })"><option value="">All branches</option><option v-for="b in data?.branches" :key="b.id" :value="b.id">{{ b.name }}</option></select>
    <select v-if="!(week && who)" class="input w-auto" aria-label="Which columns" :value="kind" @change="go({ kind: ($event.target as HTMLSelectElement).value || undefined })"><option value="">Everything</option><option v-for="(title, key) in kinds" :key="key" :value="key">{{ title }}</option></select>
  </div>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-[36rem] rounded-xl" aria-label="Loading" />
  <div v-else-if="!data.resources.length" class="panel p-8 text-center">
    <h2 class="font-semibold">Nothing can be booked yet</h2><p class="mx-auto mt-1 max-w-md text-sm text-quiet">Add working hours, then the people, rooms or equipment, then a service that needs them.</p>
    <div class="mt-4 flex flex-wrap justify-center gap-2"><UButton v-if="can('bookings.schedule.create')" to="/r/bookings.schedule/new">Add working hours</UButton><UButton v-if="can('bookings.resource.create')" color="neutral" variant="outline" to="/r/bookings.resource/new">Add a person or room</UButton></div>
  </div>
  <p v-else-if="!columns.length" class="panel p-8 text-center text-quiet">There are none of these.</p>
  <section v-else class="panel overflow-hidden" aria-label="Calendar">
    <div v-if="week" class="flex border-b border-line lg:hidden" role="tablist" aria-label="Day">
      <button v-for="(c, i) in columns" :key="c.key" type="button" role="tab" :aria-selected="column === i" class="-mb-px flex-1 border-b-2 py-2 text-center text-xs" :class="column === i ? 'border-brand font-medium text-brand' : 'border-transparent text-quiet'" @click="column = i"><span class="block">{{ dayText(c.date, { weekday: 'short' }) }}</span><span class="block text-sm" :class="c.date === data.today && 'font-semibold underline underline-offset-4'">{{ Number(c.date.slice(8)) }}</span><span class="mx-auto mt-0.5 block size-1 rounded-full" :class="c.blocks.length ? 'bg-brand' : 'bg-transparent'" /></button>
    </div>
    <div v-else-if="columns.length > 1" class="border-b border-line p-3 lg:hidden"><select v-model.number="column" class="input" aria-label="Column"><option v-for="(c, i) in columns" :key="c.key" :value="i">{{ c.title }}{{ c.blocks.length ? ` (${c.blocks.length})` : '' }}</option></select></div>
    <div tabindex="0" role="region" aria-label="Times of the day" class="max-h-[calc(100dvh-15rem)] min-h-96 overflow-auto">
      <div class="flex min-w-full" :class="!week && 'lg:w-max'">
        <div class="sticky left-0 z-20 w-14 shrink-0 border-r border-line bg-panel" aria-hidden="true">
          <div class="sticky top-0 z-10 hidden h-13 border-b border-line bg-panel lg:block" />
          <div class="relative" :style="{ height: `${marks.length * 60 * size}px` }"><span v-for="(m, i) in marks" :key="m" class="absolute right-2 text-xs text-quiet tabular-nums" :class="i ? '-translate-y-1/2' : 'pt-1'" :style="{ top: `${(m - hours.from) * size}px` }">{{ clock(m) }}</span></div>
        </div>
        <div v-for="(c, i) in columns" :key="c.key" role="group" :aria-label="week ? longDay(c.date) : c.title" class="min-w-0 flex-1 border-line lg:border-l lg:first-of-type:border-l-0" :class="[i !== column && 'max-lg:hidden', week ? 'lg:min-w-24' : 'lg:min-w-44']">
          <div class="sticky top-0 z-10 hidden h-13 flex-col justify-center border-b border-line bg-panel px-3 text-sm lg:flex" :title="c.off ?? c.title"><span class="truncate font-medium" :class="week && c.date === data.today && 'text-brand'">{{ c.title }}</span><span v-if="c.off || c.about" class="truncate text-xs text-quiet">{{ c.off ? 'Closed' : c.about }}</span></div>
          <div
            class="desk relative" :class="mayBook && 'cursor-copy'" :style="{ height: `${marks.length * 60 * size}px` }" @click="free(c, $event)"
            @dragover.prevent="dragged && (over = { key: c.key, minute: minuteAt($event, dragged.grabbed) })" @drop.prevent="drop(c, $event)"
          >
            <div v-for="o in c.open" :key="o.from" class="pointer-events-none absolute inset-x-0 bg-panel" :style="place(o.from, o.to)" />
            <div v-for="m in marks.slice(1)" :key="m" class="pointer-events-none absolute inset-x-0 border-t border-line" :style="{ top: `${(m - hours.from) * size}px` }" />
            <p v-if="c.off" class="pointer-events-none absolute inset-x-2 top-3 text-center text-sm text-quiet lg:hidden">{{ c.off }}</p>
            <template v-for="b in c.blocks" :key="`${b.id}${b.from}`">
              <div v-if="b.prepare" class="around pointer-events-none absolute inset-x-1 rounded-t-md" title="Preparation" :style="place(Math.max(b.from - b.prepare, hours.from), b.from)" />
              <div v-if="b.clean" class="around pointer-events-none absolute inset-x-1 rounded-b-md" title="Cleaning" :style="place(b.to, Math.min(b.to + b.clean, hours.to))" />
              <component
                :is="b.id ? 'button' : 'div'" :type="b.id ? 'button' : undefined" :draggable="b.canMove" :aria-label="says(b)" :title="says(b)" class="absolute inset-x-1 overflow-hidden rounded-md border border-l-3 px-2 text-left text-xs leading-4.5 shadow-xs"
                :class="[look(b), b.canMove && 'cursor-grab', dragged?.block === b && 'opacity-50', b.to - b.from >= 45 ? 'py-1' : '']" :style="place(b.from, b.to)" @click="b.id && (chosen = b)" @dragstart="drag(b, $event)" @dragend="dragged = over = null"
              ><span class="flex items-center gap-1 font-medium"><UIcon v-if="states[b.state ?? '']" :name="states[b.state!]!" class="size-3.5 shrink-0" /><span class="truncate">{{ b.title }}</span></span><span v-if="b.to - b.from >= 30" class="block truncate">{{ b.about }}</span><span v-if="b.to - b.from >= 45" class="block truncate tabular-nums">{{ clock(b.from) }} to {{ clock(b.to) }}</span></component>
            </template>
            <div v-if="dragged && over?.key === c.key" class="pointer-events-none absolute inset-x-1 rounded-md border-2 border-dashed border-brand bg-brand/10 px-2 text-xs font-medium text-brand" :style="place(over.minute, over.minute + dragged.block.to - dragged.block.from)">{{ clock(over.minute) }}</div>
            <div v-if="nowAt(c) !== null" class="pointer-events-none absolute inset-x-0 border-t-2 border-bad" :style="{ top: `${(nowAt(c)! - hours.from) * size}px` }"><span class="absolute -top-1.25 -left-1 size-2 rounded-full bg-bad" /></div>
          </div>
        </div>
      </div>
    </div>
  </section>
  <p v-if="data?.resources.length && mayBook" class="mt-3 text-sm text-quiet">Click a free place to book it. <span class="hidden lg:inline">Drag a booking to move it, or open it and choose Move.</span></p>
  <VisitDialog v-if="visiting" :date="day < today() ? today() : day" :first="today()" @close="visiting = false" />
  <BookDialog v-if="booking && data" v-bind="booking" :resources="data.resources" @close="booking = null" />
  <BlockDialog v-if="chosen" :block="chosen" @close="chosen = null" @move="moveChosen" @cancel="cancelChosen" />
  <MoveDialog v-if="moving && data" :moving :resources="data.resources" @close="moving = null" />
  <CancelDialog v-if="cancelling" :id="cancelling.id!" :title="cancelling.title" @close="cancelling = null" />
</template>

<style scoped>
/* Closed hours are shaded; the lines mean preparing and cleaning. */
.desk { background: repeating-linear-gradient(-45deg, var(--ui-bg-elevated) 0 6px, var(--panel) 6px 12px); }
.around { background: repeating-linear-gradient(45deg, color-mix(in oklab, var(--ui-text-muted) 28%, transparent) 0 2px, transparent 2px 6px); }
</style>

<script setup lang="ts">
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoment, fromWallClock, today, toWallClock } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import SlotDialog from './SlotDialog.vue'
import { JOBS, clockOf, dayAfter, dayName, dropped, hours, many, minutesOf, time, type Bay, type Plan, type Slot, type Waiting } from './kit'

/** One row for each lift. A car is dragged to a lift and an hour, or planned with the button on it. */
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const day = ref(typeof route.query.day === 'string' && /^\d{4}-\d\d-\d\d$/.test(route.query.day) ? route.query.day : today())
watch(day, (d) => void router.replace({ query: { ...route.query, day: d === today() ? undefined : d } }))
const { data: p, error } = useQuery({ queryKey: computed(() => ['garage', 'plan', day.value]), queryFn: () => get<Plan>(`/api/garage/plan?day=${day.value}`), refetchInterval: 30_000, placeholderData: keepPreviousData, enabled: computed(() => !!day.value) })
const refresh = () => Promise.all(['garage', 'record', 'list', 'side'].map((k) => client.invalidateQueries({ queryKey: [k] })))
/** Minutes of this day. What began the day before starts at midnight. */
const at = (moment: string) => { const w = toWallClock(moment); const d = w.slice(0, 10); return d < p.value!.day ? 0 : d > p.value!.day ? 1440 : minutesOf(w.slice(11, 16)) }
const span = (s: Slot) => ({ from: at(s.startsAt), to: at(s.endsAt) })
const long = (s: Slot) => Math.round((new Date(s.endsAt).getTime() - new Date(s.startsAt).getTime()) / 60_000)
const shown = computed(() => hours(p.value!.opens, p.value!.closes, p.value!.slots.map(span)))
const marks = computed(() => Array.from({ length: (shown.value.to - shown.value.from) / 60 }, (_, i) => shown.value.from + i * 60))
const place = (from: number, to: number) => ({ left: `${((from - shown.value.from) / (shown.value.to - shown.value.from)) * 100}%`, width: `${((to - from) / (shown.value.to - shown.value.from)) * 100}%` })
const now = computed(() => { if (!p.value || p.value.day !== today()) return null; const m = at(new Date().toISOString()); return m > shown.value.from && m < shown.value.to ? place(m, m).left : null })
const LOOKS: Record<string, string> = { BOOKED: 'border-line bg-canvas', PARTS: 'border-(--ui-warning) bg-warning/15', QUOTED: 'border-(--ui-warning) bg-warning/15', WORKING: 'border-(--ui-success) bg-success/15', TESTING: 'border-(--ui-success) bg-success/15' }

type Open = InstanceType<typeof SlotDialog>['$props']['entry']
const ofSlot = (s: Slot): Open => ({ id: s.id, job: s.job, number: s.number, car: s.car, bay: s.bay, startsAt: s.startsAt, minutes: long(s), person: s.person, waits: s.waits, note: s.note })
const ofWaiting = (w: Waiting): Open => ({ id: null, job: w.job, number: w.number, car: w.car, bay: '', startsAt: fromWallClock(`${day.value}T${p.value!.opens.slice(0, 5)}`), minutes: w.minutes, person: null, waits: false, note: null })
const planning = ref<Open | null>(null)
const dragged = ref<Open | null>(null)
const over = ref('')
async function drop(b: Bay, e: DragEvent) {
  const s = dragged.value
  dragged.value = null
  over.value = ''
  if (!s || b.outOfUse) return
  const box = (e.currentTarget as HTMLElement).getBoundingClientRect()
  const from = fromWallClock(`${p.value!.day}T${clockOf(dropped((e.clientX - box.left) / box.width, shown.value))}`)
  if (!from) return
  await attempt(() => post('/api/garage/slots', { id: s.id, job: s.job, bay: b.id, startsAt: from, endsAt: new Date(new Date(from).getTime() + s.minutes * 60_000).toISOString(), person: s.person, waits: s.waits, note: s.note }), `${s.number} is planned`)
  await refresh()
}
const full = (l: { planned: number; room: number }) => (l.room ? Math.round((l.planned / l.room) * 100) : 0)
</script>

<template>
  <PageHeader title="Plan of the lifts" :note="p ? `${many(p.slots.length, 'car')} on this day, ${p.waiting.length} to plan` : undefined" />
  <p v-if="error && !p" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!p" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <template v-else>
    <div class="mb-4 flex flex-wrap items-center gap-3 text-sm"><div class="flex items-center gap-1"><UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Day before" @click="day = dayAfter(day, -1)" /><input v-model="day" type="date" class="input w-40" aria-label="Day" required><UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Day after" @click="day = dayAfter(day, 1)" /></div><UButton v-if="day !== today()" color="neutral" variant="ghost" @click="day = today()">Today</UButton><span v-if="!p.open" class="text-warning">Closed on this day</span></div>
    <ul class="mb-4 grid grid-cols-7 gap-1.5 text-xs sm:gap-2" aria-label="How full the next days are"><li v-for="l in p.load" :key="l.day"><button type="button" class="w-full rounded-md border p-1.5 text-left sm:p-2" :class="[l.day === p.day ? 'border-brand' : 'border-line', l.open ? 'bg-panel' : 'text-quiet']" :aria-pressed="l.day === p.day" @click="day = l.day"><span class="block truncate max-sm:hidden">{{ dayName(l.day) }}</span><span class="block text-center sm:hidden">{{ dayName(l.day).slice(0, 3) }}<b class="block text-sm">{{ Number(l.day.slice(8)) }}</b></span><template v-if="l.open"><span class="mt-1 block h-1.5 overflow-hidden rounded-full bg-line" aria-hidden="true"><span class="block h-full" :class="full(l) >= 90 ? 'bg-(--ui-error)' : 'bg-brand'" :style="{ width: `${Math.min(100, full(l))}%` }" /></span><span class="mt-0.5 block tabular-nums max-sm:text-center">{{ full(l) }}%</span></template><span v-else class="mt-1 block max-sm:sr-only">Closed</span></button></li></ul>
    <p v-if="!p.bays.length" class="panel mb-4 p-4 text-sm">There is no lift yet. <RouterLink to="/r/garage.bay/new" class="link">Add the first one.</RouterLink></p>
    <div class="grid grid-cols-1 items-start gap-4 text-sm xl:grid-cols-[18rem_minmax(0,1fr)]">
      <section class="panel p-3" aria-label="To be planned"><h2 class="flex items-center justify-between pb-2 font-semibold">To be planned<span class="rounded-full bg-canvas px-2 text-xs font-normal text-quiet">{{ p.waiting.length }}</span></h2><p v-if="!p.waiting.length" class="py-4 text-quiet">Every car has its lift.</p>
        <ul class="max-h-[60vh] space-y-2 overflow-y-auto"><li v-for="w in p.waiting" :key="w.job"><article class="rounded-md border border-l-4 border-line bg-panel p-3" :class="[w.priority === 'NOW' ? 'border-l-(--ui-error)' : w.priority === 'SOON' ? 'border-l-(--ui-warning)' : '', p.canPlan && 'cursor-grab']" :draggable="p.canPlan" :aria-label="`${w.number}, ${w.car}`" @dragstart="dragged = ofWaiting(w)" @dragend="dragged = null; over = ''"><p class="flex justify-between gap-2"><RouterLink :to="`/r/repairs.job/${w.job}`" class="link min-w-0 font-medium break-words">{{ w.car }}</RouterLink><span class="shrink-0 text-quiet">{{ time(w.minutes) }}</span></p><p class="line-clamp-2 break-words">{{ w.problem }}</p><p class="text-quiet">{{ w.contact }}, {{ JOBS[w.state] }}</p><p v-if="w.promisedAt" class="text-quiet">Promised for {{ formatMoment(w.promisedAt) }}</p><UButton v-if="p.canPlan" size="sm" color="neutral" variant="outline" class="mt-2" @click="planning = ofWaiting(w)">Plan</UButton></article></li></ul></section>
      <section v-if="p.bays.length" class="panel overflow-x-auto" aria-label="Lifts"><div class="min-w-[46rem]">
        <div class="flex border-b border-line text-xs text-quiet"><span class="w-32 shrink-0 p-2">Lift</span><div class="relative h-8 flex-1"><span v-for="m in marks.filter((_, i) => marks.length < 13 || i % 2 === 0)" :key="m" class="absolute top-2 pl-1 tabular-nums" :style="{ left: place(m, m).left }">{{ clockOf(m) }}</span></div></div>
        <div v-for="b in p.bays" :key="b.id" class="flex border-b border-line last:border-0"><RouterLink :to="`/r/garage.bay/${b.id}`" class="w-32 shrink-0 p-2 font-medium break-words hover:text-brand">{{ b.name }}<span v-if="b.outOfUse" class="block text-xs font-normal text-bad">Out of use</span></RouterLink>
          <div class="relative h-24 flex-1 transition-colors" :class="[over === b.id && 'bg-brand/5', b.outOfUse && 'bg-canvas']" @dragover="dragged && !b.outOfUse && ($event.preventDefault(), (over = b.id))" @dragleave="over === b.id && (over = '')" @drop.prevent="drop(b, $event)"><span v-for="m in marks" :key="m" class="pointer-events-none absolute inset-y-0 border-l border-line/60" :style="{ left: place(m, m).left }" /><span v-if="now" class="pointer-events-none absolute inset-y-0 z-10 border-l-2 border-(--ui-error)" :style="{ left: now }" />
            <button v-for="s in p.slots.filter((x) => x.bay === b.id)" :key="s.id" type="button" class="absolute inset-y-1.5 overflow-hidden rounded-md border border-l-4 px-1.5 py-1 text-left text-xs leading-tight" :class="[LOOKS[s.state] ?? 'border-brand bg-brand/10', p.canPlan && 'cursor-grab', dragged?.id === s.id && 'opacity-50']" :style="place(span(s).from, span(s).to)" :draggable="p.canPlan" :title="`${s.car}, ${s.contact}: ${s.problem}`" @dragstart="dragged = ofSlot(s)" @dragend="dragged = null; over = ''" @click="p.canPlan ? (planning = ofSlot(s)) : router.push(`/r/repairs.job/${s.job}`)"><span class="block truncate font-medium">{{ s.car }}</span><span class="block truncate">{{ s.problem }}</span><span class="block truncate text-quiet">{{ s.personName ?? 'Nobody yet' }}</span><span v-if="s.waits" class="block truncate font-medium">Waits here</span></button></div></div>
      </div></section>
    </div>
    <SlotDialog v-if="planning" :entry="planning" :bays="p.bays" :people="p.people" @close="planning = null" @done="planning = null; refresh()" />
  </template>
</template>

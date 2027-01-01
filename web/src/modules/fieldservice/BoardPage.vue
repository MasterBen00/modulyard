<script setup lang="ts">
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, fromWallClock, today, toWallClock } from '../../core/format'
import { newWith } from '../../core/records/types'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import PlaceMap from '../../core/ui/PlaceMap.vue'
import { attempt } from '../../core/ui/toast'
import PlanDialog from './PlanDialog.vue'
import { LOOKS, PARTS, STATES, clockOf, dayAfter, dropped, hours, many, minutesOf, mondayOf, rows, time, type Board, type Card, type Worker } from './kit'

/** Who goes where. A visit is dragged to a person and an hour, or planned with the button on it. */
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const day = ref(typeof route.query.day === 'string' && /^\d{4}-\d\d-\d\d$/.test(route.query.day) ? route.query.day : today())
const view = ref(localStorage.getItem('fieldservice-view') ?? 'DAY')
watch(view, (v) => localStorage.setItem('fieldservice-view', v))
watch(day, (d) => void router.replace({ query: { ...route.query, day: d === today() ? undefined : d } }))
const week = computed(() => view.value === 'WEEK')
const first = computed(() => (week.value ? mondayOf(day.value) : day.value))
const { data: b, error } = useQuery({ queryKey: computed(() => ['fieldservice', 'board', first.value, week.value]), queryFn: () => get<Board>(`/api/fieldservice/board?from=${first.value}&days=${week.value ? 7 : 1}`), refetchInterval: 30_000, placeholderData: keepPreviousData })
const refresh = () => Promise.all(['fieldservice', 'record', 'list', 'side'].map((k) => client.invalidateQueries({ queryKey: [k] })))

const search = ref('')
const hit = (c: Card) => { const q = search.value.trim().toLowerCase(); return !q || [c.number, c.site, c.contact, c.address, c.area, c.kind, c.problem].some((t) => t?.toLowerCase().includes(q)) }
const waiting = computed(() => (b.value?.waiting ?? []).filter(hit))
/** Minutes of the day, in the time of the company. */
const at = (moment: string) => minutesOf(toWallClock(moment).slice(11, 16))
const on = (moment: string) => toWallClock(moment).slice(0, 10)
const span = (c: Card) => ({ from: at(c.startsAt!), to: Math.min(1440, at(c.startsAt!) + c.minutes) })
const shown = computed(() => hours([...(b.value?.workers ?? []).map((w) => ({ from: minutesOf(w.starts), to: minutesOf(w.ends) })), ...(b.value?.planned ?? []).map(span)]))
const marks = computed(() => Array.from({ length: (shown.value.to - shown.value.from) / 60 }, (_, i) => shown.value.from + i * 60))
const place = (from: number, to: number) => ({ left: `${((from - shown.value.from) / (shown.value.to - shown.value.from)) * 100}%`, width: `${((to - from) / (shown.value.to - shown.value.from)) * 100}%` })
const lanes = computed(() => (b.value?.workers ?? []).map((w) => {
  const cards = b.value!.planned.filter((c) => c.worker === w.id)
  const row = rows(cards.map(span))
  return { w, cards: cards.map((c, i) => ({ c, row: row[i]! })), rows: Math.max(1, ...row.map((r) => r + 1)), minutes: cards.reduce((sum, c) => sum + c.minutes, 0), works: w.works.includes(first.value), away: w.away.map((s) => ({ from: on(s.from) < first.value ? 0 : at(s.from), to: on(s.to) > first.value ? 1440 : at(s.to) })).filter((s) => s.to > shown.value.from && s.from < shown.value.to).map((s) => ({ from: Math.max(s.from, shown.value.from), to: Math.min(s.to, shown.value.to) })) }
}))
const days = computed(() => Array.from({ length: 7 }, (_, i) => dayAfter(first.value, i)))
const inside = (w: Worker, d: string) => (b.value?.planned ?? []).filter((c) => c.worker === w.id && on(c.startsAt!) === d)
const dayName = (d: string) => new Intl.DateTimeFormat(undefined, { weekday: 'short', day: 'numeric', timeZone: 'UTC' }).format(new Date(`${d}T00:00:00Z`))
const now = computed(() => { const m = at(new Date().toISOString()); return !week.value && first.value === today() && m > shown.value.from && m < shown.value.to ? place(m, m).left : null })

const dragged = ref<Card | null>(null)
const over = ref('')
const planning = ref<Card | null>(null)
const mayMove = (c: Card) => !!b.value?.canPlan && ['ASKED', 'PLANNED'].includes(c.state)
async function put(card: Card, worker: string | null, startsAt: string | null) {
  await attempt(() => post(`/api/fieldservice/visits/${card.id}/plan`, { workerId: worker, startsAt }), startsAt ? `${card.number} is planned` : `${card.number} waits to be planned`)
  await refresh()
}
function dropDay(w: Worker, e: DragEvent) {
  const c = dragged.value
  dragged.value = null
  over.value = ''
  if (!c) return
  const box = (e.currentTarget as HTMLElement).getBoundingClientRect()
  void put(c, w.id, fromWallClock(`${first.value}T${clockOf(dropped((e.clientX - box.left) / box.width, shown.value))}`))
}
/** In the week, a visit keeps its hour, or begins after the last one of that day. */
function dropWeek(w: Worker, d: string) {
  const c = dragged.value
  dragged.value = null
  over.value = ''
  if (!c) return
  const last = Math.max(minutesOf(w.starts), ...inside(w, d).filter((x) => x.id !== c.id).map((x) => span(x).to))
  void put(c, w.id, fromWallClock(`${d}T${clockOf(c.startsAt ? at(c.startsAt) : Math.min(1425, Math.ceil(last / 15) * 15))}`))
}
function dropBack() { const c = dragged.value; dragged.value = null; over.value = ''; if (c?.worker) void put(c, null, null) }
const name = (id: string | null) => b.value?.workers.find((w) => w.id === id)?.name
const dots = computed(() => [...(b.value?.planned ?? []), ...waiting.value].filter((c) => c.lat !== null && c.lng !== null).map((c) => ({ lat: Number(c.lat), lng: Number(c.lng), title: `${c.site}: ${name(c.worker) ?? 'nobody yet'}`, card: c })))
const picked = ref<Card[]>([])
</script>

<template>
  <PageHeader title="Planning board" :note="b ? `${many(b.planned.length, 'visit')} planned, ${b.waiting.length} to plan` : undefined"><UButton v-if="can('fieldservice.visit.create')" icon="i-lucide-plus" :to="newWith('fieldservice.visit', {}, {})">New visit</UButton></PageHeader>
  <p v-if="error && !b" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!b" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <template v-else>
    <div class="mb-4 flex flex-wrap items-center gap-3 text-sm">
      <div class="flex items-center gap-1"><UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" :aria-label="week ? 'Week before' : 'Day before'" @click="day = dayAfter(day, week ? -7 : -1)" /><input v-model="day" type="date" class="input w-40" aria-label="Day" required><UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" :aria-label="week ? 'Week after' : 'Day after'" @click="day = dayAfter(day, week ? 7 : 1)" /></div>
      <UButton v-if="day !== today()" color="neutral" variant="ghost" @click="day = today()">Today</UButton>
      <div class="flex rounded-md border border-line p-0.5" role="group" aria-label="View"><button v-for="[k, t] in [['DAY', 'Day'], ['WEEK', 'Week'], ['MAP', 'Map']]" :key="k" type="button" class="rounded px-3 py-1.5" :class="view === k ? 'bg-brand/10 font-medium text-brand' : 'text-quiet'" :aria-pressed="view === k" @click="view = k!">{{ t }}</button></div>
      <input v-model="search" type="search" class="input w-full sm:w-56" placeholder="Place, customer, area" aria-label="Look for a visit">
    </div>
    <p v-if="!b.workers.length" class="panel mb-4 p-4 text-sm">Nobody goes to customers yet. <RouterLink to="/r/fieldservice.worker" class="link">Add the technicians</RouterLink> with their hours and skills first.</p>
    <div class="grid grid-cols-1 items-start gap-4 text-sm xl:grid-cols-[18rem_minmax(0,1fr)]">
      <section class="panel p-3 transition-colors" :class="over === 'WAIT' && 'border-brand bg-brand/5'" aria-label="To be planned" @dragover="dragged?.worker && ($event.preventDefault(), (over = 'WAIT'))" @dragleave="over === 'WAIT' && (over = '')" @drop.prevent="dropBack">
        <h2 class="flex items-center justify-between pb-2 font-semibold">To be planned<span class="rounded-full bg-canvas px-2 text-xs font-normal text-quiet">{{ waiting.length }}</span></h2>
        <p v-if="!waiting.length" class="py-4 text-quiet">{{ search ? 'Nothing fits what you typed.' : 'Everything is planned.' }}</p>
        <ul class="max-h-[70vh] space-y-2 overflow-y-auto"><li v-for="c in waiting" :key="c.id"><article class="rounded-md border border-l-4 border-line bg-panel p-3" :class="[c.priority === 'NOW' || c.late ? 'border-l-(--ui-error)' : c.priority === 'SOON' ? 'border-l-(--ui-warning)' : '', mayMove(c) && 'cursor-grab', dragged?.id === c.id && 'opacity-50']" :draggable="mayMove(c)" :aria-label="`${c.number}, ${c.site}`" @dragstart="dragged = c" @dragend="dragged = null; over = ''">
          <div class="flex items-start justify-between gap-2"><RouterLink :to="`/r/fieldservice.visit/${c.id}`" class="link font-medium" draggable="false">{{ c.site }}</RouterLink><span v-if="c.unseen" class="inline-flex items-center gap-1 rounded-full bg-brand px-1.5 text-xs text-white dark:text-black" :title="many(c.unseen, 'new message')"><UIcon name="i-lucide-message-circle" class="size-3" />{{ c.unseen }}</span></div>
          <p>{{ c.kind }}, {{ time(c.minutes) }}</p><p v-if="c.problem" class="line-clamp-2 text-quiet">{{ c.problem }}</p>
          <p class="mt-1 flex flex-wrap gap-x-2 text-xs text-quiet"><span>{{ c.number }}</span><span v-if="c.area">{{ c.area }}</span></p>
          <ul class="mt-1 text-xs"><li v-if="c.priority !== 'NORMAL'" :class="c.priority === 'NOW' ? 'text-bad' : 'text-warning'">{{ c.priority === 'NOW' ? 'Urgent' : 'Soon' }}</li><li v-if="c.dueOn" :class="c.late && 'text-bad'">{{ c.late ? 'Late, had to be done by' : 'To be done by' }} {{ formatDate(c.dueOn) }}</li><li v-if="c.wishOn">They would like {{ formatDate(c.wishOn) }}, {{ PARTS[c.wishPart ?? 'ANY'] }}</li></ul>
          <UButton v-if="mayMove(c)" class="mt-2" size="sm" color="neutral" variant="outline" icon="i-lucide-calendar-plus" :aria-label="`Plan ${c.number}`" @click="planning = c">Plan</UButton>
        </article></li></ul>
      </section>

      <section v-if="view === 'MAP'" class="panel overflow-hidden" aria-label="Map"><PlaceMap v-if="dots.length" :dots="dots" :height="560" label="Visits on the map" @pick="picked = $event.map((d) => d.card)" /><p v-else class="p-6 text-quiet">None of these places is on the map yet. Open a place, and find it on the map there.</p>
        <ul v-if="picked.length" class="divide-y divide-line px-4" aria-label="Visits here"><li v-for="c in picked" :key="c.id" class="flex flex-wrap items-center justify-between gap-2 py-3"><span><RouterLink :to="`/r/fieldservice.visit/${c.id}`" class="link">{{ c.number }}</RouterLink>, {{ c.site }}<span class="block text-quiet">{{ c.kind }}. {{ c.startsAt ? `${name(c.worker) ?? ''}, ${toWallClock(c.startsAt).slice(11)}` : 'Nobody goes yet' }}</span></span><UButton v-if="mayMove(c)" size="sm" color="neutral" variant="outline" @click="planning = c">Plan</UButton></li></ul>
      </section>

      <div v-else-if="week" class="panel overflow-x-auto" tabindex="0" role="region" aria-label="The week">
        <table class="w-full min-w-[56rem] table-fixed border-collapse"><thead><tr><th class="w-32 p-2 text-left font-semibold">Technician</th><th v-for="d in days" :key="d" class="border-l border-line p-2 text-left font-semibold" :class="d === today() && 'text-brand'">{{ dayName(d) }}</th></tr></thead>
          <tbody><tr v-for="w in b.workers" :key="w.id" class="border-t border-line align-top"><th scope="row" class="p-2 text-left font-medium">{{ w.name }}<span v-if="w.area" class="block text-xs font-normal text-quiet">{{ w.area }}</span></th>
            <td v-for="d in days" :key="d" class="h-20 border-l border-line p-1" :class="[!w.works.includes(d) && 'bg-canvas', over === w.id + d && 'bg-brand/10']" @dragover="dragged && ($event.preventDefault(), (over = w.id + d))" @dragleave="over === w.id + d && (over = '')" @drop.prevent="dropWeek(w, d)">
              <article v-for="c in inside(w, d)" :key="c.id" class="mb-1 rounded border-l-4 p-1.5 text-xs" :class="[LOOKS[c.state], mayMove(c) && 'cursor-grab', !hit(c) && 'opacity-30']" :draggable="mayMove(c)" @dragstart="dragged = c" @dragend="dragged = null; over = ''"><RouterLink :to="`/r/fieldservice.visit/${c.id}`" class="font-medium hover:underline" draggable="false">{{ toWallClock(c.startsAt).slice(11) }} {{ c.site }}</RouterLink><span class="block">{{ c.kind }}</span><span v-if="c.late" class="block text-bad">Late</span></article>
            </td></tr></tbody></table>
      </div>

      <div v-else class="panel overflow-x-auto" tabindex="0" role="region" aria-label="The day"><div :style="{ minWidth: `${Math.max(48, 9 + marks.length * 3.5)}rem` }">
        <div class="flex border-b border-line text-xs text-quiet"><span class="w-36 shrink-0 p-2">{{ formatDate(first) }}</span><div class="relative h-8 flex-1"><span v-for="m in marks" :key="m" class="absolute top-2 pl-1" :style="{ left: place(m, m).left }">{{ clockOf(m) }}</span></div></div>
        <div v-for="l in lanes" :key="l.w.id" class="flex border-b border-line last:border-0"><div class="w-36 shrink-0 p-2"><p class="font-medium">{{ l.w.name }}</p><p class="text-xs text-quiet">{{ l.works ? time(l.minutes) : 'Does not work' }}{{ l.w.area ? `, ${l.w.area}` : '' }}</p></div>
          <div class="relative flex-1 transition-colors" :class="[!l.works && 'bg-canvas', over === l.w.id && 'bg-brand/10']" :style="{ height: `${l.rows * 64 + 8}px` }" :aria-label="`Day of ${l.w.name}`" role="group" @dragover="dragged && ($event.preventDefault(), (over = l.w.id))" @dragleave="over === l.w.id && (over = '')" @drop.prevent="dropDay(l.w, $event)">
            <span v-for="m in marks" :key="m" class="absolute inset-y-0 border-l border-line/60" :style="{ left: place(m, m).left }" aria-hidden="true" />
            <template v-if="l.works"><span v-if="minutesOf(l.w.starts) > shown.from" class="absolute inset-y-0 bg-canvas" :style="place(shown.from, minutesOf(l.w.starts))" aria-hidden="true" /><span v-if="minutesOf(l.w.ends) < shown.to" class="absolute inset-y-0 bg-canvas" :style="place(minutesOf(l.w.ends), shown.to)" aria-hidden="true" /></template>
            <span v-for="(s, i) in l.away" :key="i" class="absolute inset-y-0 grid place-items-center overflow-hidden bg-line/60 text-xs" :style="place(s.from, s.to)">Away</span>
            <span v-if="now" class="absolute inset-y-0 z-10 border-l-2 border-(--ui-error)" :style="{ left: now }" title="Now" />
            <article v-for="{ c, row } in l.cards" :key="c.id" class="absolute z-10 h-14 overflow-hidden rounded border-l-4 px-2 py-1 text-xs" :class="[LOOKS[c.state], mayMove(c) && 'cursor-grab', !hit(c) && 'opacity-30', dragged?.id === c.id && 'opacity-50']" :style="{ ...place(span(c).from, span(c).to), top: `${row * 64 + 4}px` }" :draggable="mayMove(c)" :title="`${toWallClock(c.startsAt).slice(11)} ${c.site}, ${c.kind}, ${STATES[c.state]}`" @dragstart="dragged = c" @dragend="dragged = null; over = ''">
              <RouterLink :to="`/r/fieldservice.visit/${c.id}`" class="block truncate font-medium hover:underline" draggable="false">{{ c.site }}</RouterLink><span class="block truncate">{{ toWallClock(c.startsAt).slice(11) }}, {{ c.kind }}</span><span class="block truncate" :class="c.late && 'text-bad'">{{ c.late ? 'Late' : STATES[c.state] }}</span>
            </article>
          </div></div>
      </div></div>
    </div>
  </template>
  <PlanDialog v-if="planning" :visit="planning" :workers="b?.workers" @close="planning = null" @done="planning = null; refresh()" />
</template>

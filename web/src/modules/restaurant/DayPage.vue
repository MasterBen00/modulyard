<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, nextTick, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, today } from '../../core/format'
import { newWith } from '../../core/records/types'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt } from '../../core/ui/toast'
import { COMING, freeNow, HERE, hours, minutesSince, place, rooms, type Day, type Party, type Waiting } from './day'

/** The host's screen: who comes, who sits where, and who waits. */
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const date = computed(() => (/^\d{4}-\d{2}-\d{2}$/.test(String(route.query.date ?? '')) ? String(route.query.date) : today()))
const isToday = computed(() => date.value === today())
const { data, error } = useQuery({ queryKey: computed(() => ['restaurant', 'day', date.value]), queryFn: () => get<Day>(`/api/restaurant/day?date=${date.value}`), refetchInterval: 30_000, placeholderData: (d) => d })
const now = ref(Date.now())
const clock = setInterval(() => { now.value = Date.now() }, 20_000)
onUnmounted(() => clearInterval(clock))
const refresh = () => Promise.all([['restaurant'], ['record'], ['list'], ['side']].map((queryKey) => client.invalidateQueries({ queryKey })))

function go(day: string) { void router.replace({ query: day === today() ? {} : { date: day } }) }
function move(by: number) { const d = new Date(`${date.value}T12:00:00Z`); d.setUTCDate(d.getUTCDate() + by); go(d.toISOString().slice(0, 10)) }
const at = (moment: string) => new Intl.DateTimeFormat('en-GB', { hour: '2-digit', minute: '2-digit', timeZone: data.value?.timeZone }).format(new Date(moment))

const heads = computed(() => (data.value ? hours(data.value.starts, data.value.ends) : []))
const areas = computed(() => rooms(data.value?.tables ?? []))
const here = computed(() => data.value?.parties.filter((p) => HERE.includes(p.state)) ?? [])
const gone = computed(() => data.value?.parties.filter((p) => !HERE.includes(p.state)) ?? [])
const names = computed(() => new Map(data.value?.tables.map((t) => [t.id, t.name])))
const tablesOf = (p: Party) => p.tables.map((t) => names.value.get(t) ?? '?').join(' + ')
const free = computed(() => (data.value ? freeNow(data.value, now.value) : []))
const nowLine = computed(() => (data.value && isToday.value && now.value > Date.parse(data.value.starts) && now.value < Date.parse(data.value.ends) ? place(data.value.starts, new Date(now.value).toISOString(), data.value.starts, data.value.ends).width : null))
/** A long day opens at the hour it is now. */
const board = ref<HTMLElement>()
watch(() => [date.value, !!data.value] as const, async () => { await nextTick(); if (board.value && nowLine.value) board.value.scrollLeft = (parseFloat(nowLine.value) / 100) * (board.value.scrollWidth - 144) - 120 }, { immediate: true })
const guests = computed(() => here.value.reduce((sum, p) => sum + p.people, 0))
const sitting = computed(() => here.value.filter((p) => p.state === 'SEATED').reduce((sum, p) => sum + p.people, 0))
const over = (p: Party) => p.state === 'SEATED' && Date.parse(p.to) < now.value
const states: Record<string, string> = { BOOKED: 'Booked', CONFIRMED: 'Confirmed', SEATED: 'At the table', DONE: 'Left', NO_SHOW: 'Did not come', CANCELLED: 'Cancelled' }
function look(p: Party) {
  if (p.state === 'SEATED') return over(p) ? 'border-bad bg-bad/15' : 'border-success bg-success/15'
  if (p.state === 'DONE') return 'border-line bg-quiet/10 text-quiet'
  if (p.late) return 'border-warning bg-warning/15'
  return p.state === 'CONFIRMED' ? 'border-brand bg-brand/20' : 'border-brand bg-brand/10'
}
const says = (p: Party) => `${at(p.from)} ${p.guest}, ${p.people} people, ${p.late ? 'late' : states[p.state]}, table ${tablesOf(p)}`

async function act(p: Party, action: string, done: string) { if (await attempt(() => post(`/api/records/restaurant.reservation/${p.id}/actions/${action}`), done)) await refresh() }
async function actWaiting(w: Waiting, action: string, done: string) { if (await attempt(() => post(`/api/records/restaurant.waiting/${w.id}/actions/${action}`), done)) await refresh() }

type Doing = 'walk' | 'wait' | 'seat' | 'move'
const doing = ref<Doing | null>(null)
const which = ref<Waiting | null>(null)
const moving = ref<Party | null>(null)
const form = useForm()
const v = ref({ people: '2', name: '', phone: '', note: '', tables: [] as string[] })
const wait = ref<number | null>(null)
const titles: Record<Doing, string> = { walk: 'Guests without a reservation', wait: 'Put on the waiting list', seat: 'Choose a table', move: 'Move to another table' }
function open(kind: Doing, w: Waiting | null = null, p: Party | null = null) {
  v.value = { people: String(w?.people ?? p?.people ?? 2), name: '', phone: '', note: '', tables: p ? [...p.tables] : [] }
  which.value = w
  moving.value = p
  form.problem.value = ''
  form.fields.value = {}
  doing.value = kind
  if (kind === 'wait') void quote()
}
const people = computed(() => (/^\d{1,3}$/.test(v.value.people.trim()) ? Number(v.value.people) : 0))
async function quote() { wait.value = null; if (people.value) try { wait.value = (await get<{ minutes: number | null }>(`/api/restaurant/wait?people=${people.value}`)).minutes } catch { /* It is only a help. */ } }
const seats = computed(() => data.value?.tables.filter((t) => v.value.tables.includes(t.id)).reduce((sum, t) => sum + t.seats, 0) ?? 0)
async function save() {
  const x = v.value
  const tables = x.tables.length ? x.tables : null
  const ok = await form.submit(() => doing.value === 'walk' ? post('/api/restaurant/walk-ins', { people: people.value, name: x.name.trim() || null, phone: x.phone.trim() || null, tables })
    : doing.value === 'wait' ? post('/api/records/restaurant.waiting', { people: people.value || null, name: x.name, phone: x.phone.trim() || null, note: x.note.trim() || null })
      : doing.value === 'seat' ? post(`/api/restaurant/waiting/${which.value!.id}/seat`, { tables }) : post(`/api/restaurant/reservations/${moving.value!.id}/tables`, { tables: x.tables }))
  if (!ok) return
  doing.value = null
  await refresh()
}
const choices = computed(() => (doing.value === 'move' ? data.value?.tables.filter((t) => free.value.includes(t) || !isToday.value || moving.value?.tables.includes(t.id)) : free.value) ?? [])
</script>

<template>
  <PageHeader :title="isToday ? 'Tables today' : `Tables on ${formatDate(date)}`" :note="data ? `${guests} guests in ${here.length} ${here.length === 1 ? 'party' : 'parties'}${isToday ? `, ${sitting} at a table now` : ''}` : undefined">
    <div class="flex items-center gap-1" role="group" aria-label="Day">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="The day before" @click="move(-1)" />
      <input :value="date" type="date" class="input w-auto" aria-label="Day" @change="go(($event.target as HTMLInputElement).value || today())">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="The next day" @click="move(1)" />
    </div>
    <template v-if="data?.canAdd">
      <UButton v-if="isToday" color="neutral" variant="outline" icon="i-lucide-footprints" @click="open('walk')">Walk-in</UButton>
      <UButton v-if="isToday && can('restaurant.waiting.create')" color="neutral" variant="outline" icon="i-lucide-hourglass" @click="open('wait')">Waiting list</UButton>
      <UButton :to="newWith('restaurant.reservation', { date })" icon="i-lucide-plus">Reservation</UButton>
    </template>
  </PageHeader>
  <p v-if="error && !data" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <template v-else>
    <div class="mb-4 flex flex-wrap gap-3">
      <div v-for="s in data.services" :key="s.id" class="panel min-w-44 p-3 text-sm">
        <p class="font-medium">{{ s.name }} <span class="text-xs font-normal text-quiet">{{ at(s.from) }}</span></p>
        <p><span class="text-lg font-semibold tabular-nums">{{ s.booked }}</span> guests<span v-if="s.goal" class="text-quiet"> of {{ s.goal }} wanted</span></p>
        <div v-if="s.goal" class="mt-1 h-1.5 overflow-hidden rounded-full bg-quiet/15"><div class="h-full rounded-full bg-brand" :style="{ width: `${Math.min((s.booked / s.goal) * 100, 100)}%` }" /></div>
      </div>
      <RouterLink v-for="e in data.events" :key="e.id" :to="`/r/restaurant.event/${e.id}`" class="panel min-w-44 border-l-4 border-l-brand p-3 text-sm hover:bg-quiet/5"><p class="font-medium">{{ e.name }}</p><p class="text-quiet">{{ at(e.from) }}, {{ e.people }} people{{ e.kind === 'AWAY' ? ', elsewhere' : '' }}</p></RouterLink>
      <p v-if="!data.services.length && !data.events.length" class="panel p-3 text-sm">Closed on this day. <RouterLink v-if="can('restaurant.service.view')" to="/r/restaurant.service" class="link">Services and opening times</RouterLink></p>
    </div>

    <section v-if="data.waiting.length" class="panel mb-4 p-4 text-sm" aria-label="Waiting for a table">
      <h2 class="font-semibold">Waiting for a table</h2>
      <ul class="mt-2 divide-y divide-line">
        <li v-for="w in data.waiting" :key="w.id" class="flex flex-wrap items-center gap-x-3 gap-y-2 py-2">
          <span class="min-w-0 flex-1 basis-48"><RouterLink :to="`/r/restaurant.waiting/${w.id}`" class="link font-medium">{{ w.name }}</RouterLink>, {{ w.people }} people<span class="block text-xs" :class="w.quoted !== null && minutesSince(w.cameAt, now) > w.quoted ? 'text-bad' : 'text-quiet'">{{ minutesSince(w.cameAt, now) }} minutes{{ w.quoted !== null ? ` of ${w.quoted}` : '' }}{{ w.phone ? `, ${w.phone}` : '' }}{{ w.note ? `. ${w.note}` : '' }}</span></span>
          <span v-if="w.state === 'CALLED'" class="text-xs text-success">Called</span>
          <span v-if="data.canEdit" class="flex gap-2"><UButton v-if="w.state === 'WAITING'" size="sm" color="neutral" variant="outline" @click="actWaiting(w, 'call', 'Called')">Table is ready</UButton><UButton size="sm" @click="open('seat', w)">Seat</UButton><UButton size="sm" color="neutral" variant="ghost" @click="actWaiting(w, 'leave', 'Taken off the list')">Left</UButton></span>
        </li>
      </ul>
    </section>

    <section ref="board" class="panel hidden overflow-x-auto md:block" aria-label="Tables and times">
      <div :style="{ minWidth: `${9 + heads.length * 5}rem` }">
        <div class="flex border-b border-line text-xs text-quiet"><div class="sticky left-0 z-20 w-36 shrink-0 border-r border-line bg-panel" /><div v-for="h in heads" :key="h" class="min-w-0 flex-1 border-l border-line px-1 py-2 first-of-type:border-l-0">{{ at(h) }}</div></div>
        <template v-for="room in areas" :key="room.name">
          <p v-if="room.name" class="sticky left-0 border-b border-line bg-quiet/5 px-3 py-1 text-xs font-medium">{{ room.name }}</p>
          <div v-for="t in room.tables" :key="t.id" class="flex border-b border-line text-sm last:border-b-0" role="group" :aria-label="`Table ${t.name}`">
            <div class="sticky left-0 z-20 flex w-36 shrink-0 items-center justify-between gap-2 border-r border-line bg-panel px-3 py-2" :title="t.about ?? undefined"><span class="truncate font-medium">{{ t.name }}</span><span class="flex items-center gap-1 text-xs text-quiet"><UIcon v-if="t.order" name="i-lucide-receipt" class="size-3.5 text-success" aria-label="Has an open bill" /><UIcon v-if="t.walkIns" name="i-lucide-footprints" class="size-3.5" aria-label="Kept for guests without a reservation" />{{ t.seats }}</span></div>
            <div class="relative h-12 flex-1">
              <div v-for="(h, i) in heads.slice(1)" :key="h" class="absolute inset-y-0 border-l border-line" :style="{ left: `${((i + 1) / heads.length) * 100}%` }" />
              <div v-if="nowLine" class="absolute inset-y-0 z-[5] border-l-2 border-bad" :style="{ left: nowLine }" />
              <RouterLink v-for="p in here.filter((p) => p.tables.includes(t.id))" :key="p.id" :to="`/r/restaurant.reservation/${p.id}`" :title="says(p)" :aria-label="says(p)" class="absolute top-1.5 z-10 flex h-9 items-center gap-1 overflow-hidden rounded-md border border-l-4 px-1.5 text-xs whitespace-nowrap" :class="look(p)" :style="place(p.from, p.to, data.starts, data.ends)"><UIcon v-if="p.important" name="i-lucide-star" class="size-3.5 shrink-0" /><UIcon v-if="p.allergies" name="i-lucide-triangle-alert" class="size-3.5 shrink-0 text-warning" /><span class="truncate"><b>{{ p.people }}</b> {{ p.guest }}</span></RouterLink>
            </div>
          </div>
        </template>
      </div>
      <p v-if="!data.tables.length" class="p-4 text-sm text-quiet">There are no tables yet. <RouterLink to="/r/pos.table" class="link">Add your tables</RouterLink></p>
    </section>

    <section class="panel mt-4 p-4 text-sm" aria-label="Parties">
      <h2 class="font-semibold">Parties</h2>
      <p v-if="!here.length" class="mt-2 text-quiet">Nobody has a reservation on this day yet.</p>
      <ul v-else class="mt-2 divide-y divide-line">
        <li v-for="p in here" :key="p.id" class="flex flex-wrap items-start gap-x-4 gap-y-2 py-3" :class="p.state === 'DONE' && 'text-quiet'">
          <span class="w-12 shrink-0 font-semibold tabular-nums">{{ at(p.from) }}</span>
          <span class="min-w-0 flex-1 basis-56">
            <RouterLink :to="`/r/restaurant.reservation/${p.id}`" class="link font-medium">{{ p.guest }}</RouterLink>, {{ p.people }} people, table {{ tablesOf(p) }}
            <span class="block text-xs" :class="over(p) ? 'text-bad' : p.late ? 'text-warning' : 'text-quiet'">{{ p.late ? 'Late' : over(p) ? 'Longer than planned' : states[p.state] }}{{ p.state === 'SEATED' && p.seatedAt ? ` for ${minutesSince(p.seatedAt, now)} minutes, planned until ${at(p.to)}` : '' }}{{ p.visits ? `, visit ${p.visits + 1}` : p.channel === 'WALK_IN' ? '' : ', first visit' }}{{ p.missed ? `, did not come ${p.missed} times` : '' }}</span>
            <span v-if="p.allergies" class="mt-0.5 flex items-center gap-1 text-xs font-medium text-warning"><UIcon name="i-lucide-triangle-alert" class="size-3.5 shrink-0" />{{ p.allergies }}</span>
            <span v-if="p.wishes || p.note" class="block text-xs break-words text-quiet">{{ [p.wishes, p.note].filter(Boolean).join('. ') }}</span>
            <span v-if="p.deposit && Number(p.deposit) > Number(p.paid) && COMING.includes(p.state)" class="block text-xs text-warning">Deposit of {{ formatMoney(p.deposit) }} not paid</span>
          </span>
          <span v-if="data.canEdit && isToday" class="flex flex-wrap gap-2">
            <template v-if="COMING.includes(p.state)"><UButton size="sm" @click="act(p, 'seat', 'Seated')">Seat</UButton><UButton v-if="p.late" size="sm" color="neutral" variant="outline" @click="act(p, 'no_show', 'Written down')">Did not come</UButton></template>
            <template v-else-if="p.state === 'SEATED'"><UButton size="sm" color="neutral" variant="outline" @click="act(p, 'finish', 'The table is free')">They left</UButton><UButton size="sm" color="neutral" variant="ghost" @click="open('move', null, p)">Move</UButton></template>
          </span>
        </li>
      </ul>
      <details v-if="gone.length" class="mt-2"><summary class="cursor-pointer text-quiet">{{ gone.length }} cancelled or did not come</summary><ul class="mt-2 space-y-1"><li v-for="p in gone" :key="p.id"><RouterLink :to="`/r/restaurant.reservation/${p.id}`" class="link">{{ at(p.from) }} {{ p.guest }}</RouterLink>, {{ p.people }} people, {{ states[p.state]?.toLowerCase() }}</li></ul></details>
    </section>
  </template>

  <ModalDialog v-if="doing" :title="titles[doing]" @close="doing = null">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <TextField v-if="doing === 'walk' || doing === 'wait'" v-model="v.people" label="How many" required inputmode="numeric" :error="form.fields.value.people" @change="doing === 'wait' && quote()" />
      <p v-if="doing === 'wait'" class="text-sm" role="status">{{ wait === null ? 'We cannot say when a table for them gets free.' : wait === 0 ? 'A table should be free now.' : `Say about ${wait} minutes.` }}</p>
      <template v-if="doing === 'walk' || doing === 'wait'">
        <TextField v-model="v.name" label="Name" :required="doing === 'wait'" maxlength="200" :error="form.fields.value.name" /><TextField v-model="v.phone" label="Phone" type="tel" maxlength="40" :error="form.fields.value.phone" />
        <TextField v-if="doing === 'wait'" v-model="v.note" label="Note" maxlength="500" />
      </template>
      <fieldset v-if="doing !== 'wait'">
        <legend class="mb-1.5 text-sm font-medium">Table<span v-if="doing !== 'move'" class="font-normal text-quiet"> (empty: the best free one)</span></legend>
        <div class="flex flex-wrap gap-2"><label v-for="t in choices" :key="t.id" class="cursor-pointer rounded-md border border-line px-2.5 py-1.5 text-sm has-checked:border-brand has-checked:bg-brand/10"><input v-model="v.tables" type="checkbox" :value="t.id" class="sr-only">{{ t.name }} <span class="text-xs text-quiet">{{ t.seats }}</span></label></div>
        <p v-if="!choices.length" class="text-sm text-quiet">No table is free for the next hour.</p><p v-else-if="v.tables.length" class="mt-1 text-xs" :class="seats < people ? 'text-warning' : 'text-quiet'">{{ seats }} seats for {{ people }} people</p>
      </fieldset>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end gap-2"><UButton type="button" color="neutral" variant="outline" @click="doing = null">Cancel</UButton><UButton type="submit" :loading="form.busy.value" :disabled="doing === 'move' && !v.tables.length">{{ doing === 'wait' ? 'Put on the list' : doing === 'move' ? 'Move them' : 'Seat them' }}</UButton></div>
    </form>
  </ModalDialog>
</template>

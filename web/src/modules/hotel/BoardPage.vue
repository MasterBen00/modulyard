<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, today } from '../../core/format'
import { newWith } from '../../core/records/types'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import ShowMore from '../../core/ui/ShowMore.vue'
import { useFirst } from '../../core/ui/first'
import { attempt, toast } from '../../core/ui/toast'
import ArriveDialog from './ArriveDialog.vue'
import OfferDialog from './OfferDialog.vue'
import { CLEAN, lanes, many, place, plus, STATES, type Bar, type Board, type Room } from './kit'

/** Rooms from top to bottom, days from left to right. */
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const from = computed(() => (/^\d{4}-\d{2}-\d{2}$/.test(String(route.query.from ?? '')) ? String(route.query.from) : plus(today(), -1)))
const days = computed(() => ([7, 14, 31].includes(Number(route.query.days)) ? Number(route.query.days) : 14))
const { data, error } = useQuery({ queryKey: computed(() => ['hotel', 'board', from.value, days.value]), queryFn: () => get<Board>(`/api/hotel/board?from=${from.value}&days=${days.value}`), refetchInterval: 60_000, placeholderData: (d) => d })
const refresh = () => Promise.all([['hotel'], ['record'], ['list'], ['side']].map((queryKey) => client.invalidateQueries({ queryKey })))
function show(more: Record<string, string | undefined>) { void router.replace({ query: { ...route.query, ...more } }) }
const heads = computed(() => (data.value ? Array.from({ length: data.value.days }, (_, i) => plus(data.value!.from, i)) : []))
const word = (day: string, options: Intl.DateTimeFormatOptions) => new Intl.DateTimeFormat('en-GB', { ...options, timeZone: 'UTC' }).format(new Date(`${day}T12:00:00Z`))
const weekend = (day: string) => [0, 6].includes(new Date(`${day}T12:00:00Z`).getUTCDay())
// A big hotel has thousands of rooms, so each room finds its stays at once, and the last rooms come when somebody asks.
const { shown: rooms, left: roomsLeft, more: moreRooms } = useFirst(() => data.value?.rooms, 200)
const byType = computed(() => Map.groupBy(rooms.value, (r) => r.type))
const openByType = computed(() => Map.groupBy(data.value?.stays.filter((s) => !s.room) ?? [], (s) => s.type))
const staysOf = computed(() => Map.groupBy(data.value?.stays.filter((s) => s.room) ?? [], (s) => s.room))
const blocksOf = computed(() => Map.groupBy(data.value?.blocks ?? [], (b) => b.room))
const kinds = computed(() => (data.value?.left ?? []).map((k) => ({ ...k, rooms: byType.value.get(k.type) ?? [], waiting: lanes(openByType.value.get(k.type) ?? []) })).filter((k) => !roomsLeft.value || k.rooms.length || k.waiting.length))
const waiting = computed(() => data.value?.stays.filter((s) => !s.room && s.state === 'BOOKED').length ?? 0)
const spot = (arrival: string, departure: string) => { const p = data.value && place(data.value.from, data.value.days, arrival, departure); return p ? { style: { left: `${p.left}%`, width: `calc(${p.width}% - 2px)` }, cut: [p.before && 'rounded-l-none', p.after && 'rounded-r-none'] } : null }
const looks: Record<string, string> = { OFFER: 'border-dashed border-warning bg-warning/10', BOOKED: 'border-brand bg-brand/15', IN_HOUSE: 'border-success bg-success/15', OUT: 'border-line bg-quiet/10 text-quiet' }
const says = (s: Bar) => `${s.guest}, ${many(s.people, 'person', 'people')}, ${formatDate(s.arrival)} to ${formatDate(s.departure)}, ${STATES[s.state]}`
const adding = ref<{ arrival: string; type: string; room?: string; roomName?: string } | null>(null)
const moving = ref<Bar | null>(null)
function free(room: Room, day: string) { return !staysOf.value.get(room.id)?.some((s) => s.arrival <= day && s.departure > day) && !blocksOf.value.get(room.id)?.some((b) => b.firstDay <= day && b.lastDay >= day) }
async function assign() {
  let n = 0
  if (await attempt(async () => { n = (await post<{ count: number }>('/api/hotel/assign', { from: from.value, to: plus(from.value, days.value - 1) })).count })) { toast(n ? `${many(n, 'reservation')} got a room` : 'Nobody could get a room'); await refresh() }
}
async function moved() { moving.value = null; toast('Moved'); await refresh() }
</script>

<template>
  <PageHeader title="Room board" note="Guests arrive in the afternoon and leave in the morning. Choose an empty day of a room to sell it.">
    <div class="flex items-center gap-1" role="group" aria-label="Days">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Earlier" @click="show({ from: plus(from, -7) })" />
      <input :value="from" type="date" class="input w-auto" aria-label="First day" @change="show({ from: ($event.target as HTMLInputElement).value || undefined })">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Later" @click="show({ from: plus(from, 7) })" />
    </div>
    <select class="input w-auto" aria-label="How many days" :value="days" @change="show({ days: ($event.target as HTMLSelectElement).value })"><option :value="7">7 days</option><option :value="14">14 days</option><option :value="31">31 days</option></select>
    <UButton v-if="can('hotel.block.create')" color="neutral" variant="outline" icon="i-lucide-construction" :to="newWith('hotel.block', {})">Out of order</UButton>
    <UButton v-if="data?.canEdit && waiting" icon="i-lucide-wand-sparkles" @click="assign">Give rooms to {{ waiting }}</UButton>
  </PageHeader>
  <p v-if="error && !data" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <p v-else-if="!data.rooms.length" class="panel p-6 text-sm">There are no rooms yet. Start with your <RouterLink to="/r/hotel.room_type" class="link">room types</RouterLink>, then add the <RouterLink to="/r/hotel.room" class="link">rooms</RouterLink> and a <RouterLink to="/r/hotel.plan" class="link">price plan</RouterLink>.</p>
  <section v-else class="panel overflow-x-auto" aria-label="Rooms and days">
    <div :style="{ minWidth: `${8 + heads.length * (days > 14 ? 2.6 : days > 7 ? 4.5 : 7)}rem` }">
      <div class="flex border-b border-line text-xs text-quiet"><div class="sticky left-0 z-20 w-32 shrink-0 border-r border-line bg-panel" /><div v-for="h in heads" :key="h" class="min-w-0 flex-1 border-l border-line py-1.5 text-center first:border-l-0" :class="[weekend(h) && 'bg-quiet/5', h === data.today && 'bg-brand/10 font-semibold text-brand']"><span class="block">{{ word(h, { weekday: days > 14 ? 'narrow' : 'short' }) }}</span><span class="block tabular-nums">{{ word(h, days > 14 ? { day: 'numeric' } : { day: 'numeric', month: 'short' }) }}</span></div></div>
      <template v-for="k in kinds" :key="k.type">
        <div class="flex border-b border-line bg-quiet/5 text-xs" role="group" :aria-label="`${k.name}, free rooms`"><div class="sticky left-0 z-20 w-32 shrink-0 truncate border-r border-line bg-panel px-3 py-1.5 font-semibold" :title="k.name">{{ k.name }}</div><div v-for="(n, i) in k.left" :key="i" class="min-w-0 flex-1 border-l border-line py-1.5 text-center tabular-nums first:border-l-0" :class="n < 0 ? 'bg-bad/15 font-semibold text-bad' : n === 0 ? 'text-quiet' : 'text-success'" :aria-label="`${formatDate(heads[i])}: ${n} free`">{{ n }}</div></div>
        <div v-for="(lane, i) in k.waiting" :key="`${k.type}-${i}`" class="flex border-b border-line text-sm" role="group" :aria-label="`${k.name} without a room`">
          <div class="sticky left-0 z-20 flex w-32 shrink-0 items-center border-r border-line bg-panel px-3 text-xs text-warning">{{ i ? '' : 'No room yet' }}</div>
          <div class="relative h-10 flex-1"><template v-for="s in lane" :key="s.id"><button v-if="spot(s.arrival, s.departure)" type="button" class="absolute top-1 h-8 cursor-pointer truncate rounded-md border px-2 text-left text-xs" :class="[looks[s.state], spot(s.arrival, s.departure)!.cut]" :style="spot(s.arrival, s.departure)!.style" :title="says(s)" :aria-label="`${says(s)}, choose a room`" @click="data.canEdit ? (moving = s) : router.push(`/r/hotel.reservation/${s.id}`)">{{ s.guest }}</button></template></div>
        </div>
        <div v-for="r in k.rooms" :key="r.id" class="flex border-b border-line text-sm" role="group" :aria-label="`Room ${r.name}`">
          <div class="sticky left-0 z-20 flex w-32 shrink-0 items-center justify-between gap-2 border-r border-line bg-panel px-3" :title="r.note ?? undefined"><RouterLink :to="`/r/hotel.room/${r.id}`" class="truncate font-medium hover:underline">{{ r.name }}</RouterLink><span class="size-2 shrink-0 rounded-full" :class="r.clean === 'DIRTY' ? 'bg-warning' : 'bg-success'" role="img" :aria-label="CLEAN[r.clean]" :title="CLEAN[r.clean]" /></div>
          <div class="relative h-10 flex-1">
            <div class="absolute inset-0 flex"><template v-for="h in heads" :key="h"><button v-if="data.canAdd && h >= data.today && free(r, h)" type="button" class="group min-w-0 flex-1 cursor-pointer border-l border-line first:border-l-0 hover:bg-brand/10" :class="weekend(h) && 'bg-quiet/5'" :aria-label="`Sell room ${r.name} from ${formatDate(h)}`" @click="adding = { arrival: h, type: r.type, room: r.id, roomName: r.name }" /><div v-else class="min-w-0 flex-1 border-l border-line first:border-l-0" :class="weekend(h) && 'bg-quiet/5'" /></template></div>
            <template v-for="s in staysOf.get(r.id)" :key="s.id"><RouterLink v-if="spot(s.arrival, s.departure)" :to="`/r/hotel.reservation/${s.id}`" class="absolute top-1 z-10 flex h-8 items-center gap-1 truncate rounded-md border px-2 text-xs hover:brightness-95" :class="[looks[s.state], spot(s.arrival, s.departure)!.cut]" :style="spot(s.arrival, s.departure)!.style" :title="says(s)" :aria-label="says(s)"><UIcon v-if="s.group" name="i-lucide-users" class="size-3 shrink-0" /><span class="truncate">{{ s.guest }}</span></RouterLink></template>
            <template v-for="b in blocksOf.get(r.id)" :key="b.id"><RouterLink v-if="spot(b.firstDay, plus(b.lastDay, 1))" :to="`/r/hotel.block/${b.id}`" class="absolute top-1 z-10 flex h-8 items-center gap-1 truncate rounded-md border border-line bg-quiet/20 px-2 text-xs text-ink" :class="spot(b.firstDay, plus(b.lastDay, 1))!.cut" :style="spot(b.firstDay, plus(b.lastDay, 1))!.style" :title="b.name" :aria-label="`${b.name}, ${formatDate(b.firstDay)} to ${formatDate(b.lastDay)}`"><UIcon :name="b.reason === 'CALENDAR' ? 'i-lucide-calendar-sync' : 'i-lucide-construction'" class="size-3 shrink-0" /><span class="truncate">{{ b.name }}</span></RouterLink></template>
          </div>
        </div>
      </template>
    </div>
    <ShowMore :left="roomsLeft" @more="moreRooms" />
  </section>
  <ul v-if="data?.rooms.length" class="mt-3 flex flex-wrap gap-x-4 gap-y-1 text-xs text-quiet" aria-label="What the colours mean"><li v-for="(look, state) in looks" :key="state" class="flex items-center gap-1.5"><span class="h-3 w-5 rounded border" :class="look" />{{ STATES[state] }}</li></ul>
  <OfferDialog v-if="adding" v-bind="adding" @close="adding = null" />
  <ArriveDialog v-if="moving" :id="moving.id" :guest="moving.guest" :room="moving.room" :departure="moving.departure" move @close="moving = null" @done="moved" />
</template>

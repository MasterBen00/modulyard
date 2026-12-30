<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, formatMoment, today } from '../../core/format'
import { newWith } from '../../core/records/types'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import ArriveDialog from './ArriveDialog.vue'
import LeaveDialog from './LeaveDialog.vue'
import OfferDialog from './OfferDialog.vue'
import { CLEAN, many, plus, STATES, type Day, type Guest } from './kit'

const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const date = computed(() => (/^\d{4}-\d{2}-\d{2}$/.test(String(route.query.date ?? '')) ? String(route.query.date) : today()))
const isToday = computed(() => date.value === today())
const { data, error } = useQuery({ queryKey: computed(() => ['hotel', 'day', date.value]), queryFn: () => get<Day>(`/api/hotel/day?date=${date.value}`), refetchInterval: 60_000, placeholderData: (d) => d })
const refresh = () => Promise.all([['hotel'], ['record'], ['list'], ['side']].map((queryKey) => client.invalidateQueries({ queryKey })))
function go(day: string) { void router.replace({ query: { ...route.query, date: day === today() ? undefined : day } }) }
type Tab = 'arrivals' | 'departures' | 'here'
const tab = computed<Tab>({ get: () => (['departures', 'here'].includes(String(route.query.show)) ? (route.query.show as Tab) : 'arrivals'), set: (show) => void router.replace({ query: { ...route.query, show: show === 'arrivals' ? undefined : show } }) })
const search = ref('')
const lists = computed(() => ({ arrivals: data.value?.arrivals ?? [], departures: data.value?.departures ?? [], here: data.value?.inHouse ?? [] }))
const open = { arrivals: (g: Guest) => ['OFFER', 'BOOKED'].includes(g.state), departures: (g: Guest) => g.state !== 'OUT', here: () => true }
const tabs = computed(() => ([['arrivals', 'Arrivals'], ['departures', 'Departures'], ['here', 'In the hotel']] as [Tab, string][]).map(([key, title]) => ({ key, title, count: lists.value[key].filter(open[key]).length })))
const shown = computed(() => {
  const text = search.value.trim().toLowerCase()
  const fits = (g: Guest) => !text || [g.guest, g.number, g.roomName, g.group, g.phone].some((x) => x?.toLowerCase().includes(text))
  const all = lists.value[tab.value].filter(fits)
  return [...all.filter(open[tab.value]), ...all.filter((g) => !open[tab.value](g))]
})
const full = computed(() => (data.value && data.value.rooms > data.value.blocked ? Math.round((data.value.sold / (data.value.rooms - data.value.blocked)) * 100) : 0))
const late = (g: Guest) => isToday.value && ((g.state === 'BOOKED' && g.arrival < today()) || (g.state === 'IN_HOUSE' && g.departure < today()))

const arriving = ref<Guest | null>(null)
const leaving = ref<Guest | null>(null)
const adding = ref(false)
async function done(text: string) { arriving.value = leaving.value = null; toast(text); await refresh() }
async function finish(id: string) { if (await attempt(() => post(`/api/records/hotel.request/${id}/actions/done`), 'Done')) await refresh() }
async function assign() {
  let n = 0
  if (await attempt(async () => { n = (await post<{ count: number }>('/api/hotel/assign', { from: date.value, to: date.value })).count })) { toast(n ? `${many(n, 'reservation')} got a room` : 'Nobody could get a room'); await refresh() }
}

interface Closing { date: string; closed: boolean; coming: { id: string; number: string; guest: string; fee: string }[]; staying: { id: string; number: string; guest: string; room: string | null }[]; inHouse: number; rooms: number; toCharge: string }
const closing = ref<Closing | null>(null)
const noShows = ref(false)
const form = useForm()
async function openClosing() { noShows.value = false; form.problem.value = ''; await attempt(async () => { closing.value = await get<Closing>(`/api/hotel/closing?date=${date.value}`) }) }
async function close() { if (await form.submit(() => post('/api/hotel/closing', { date: closing.value!.date, noShows: noShows.value }))) { closing.value = null; toast('The day is closed'); await refresh() } }
</script>

<template>
  <PageHeader :title="isToday ? 'Front desk' : `Front desk, ${formatDate(date)}`" :note="data ? `${data.sold} of ${data.rooms - data.blocked} rooms sold for the night, ${many(data.guests, 'guest')}` : undefined">
    <div class="flex items-center gap-1" role="group" aria-label="Day">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="The day before" @click="go(plus(date, -1))" />
      <input :value="date" type="date" class="input w-auto" aria-label="Day" @change="go(($event.target as HTMLInputElement).value || today())">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="The next day" @click="go(plus(date, 1))" />
    </div>
    <UButton v-if="data?.canClose && date <= today()" color="neutral" variant="outline" icon="i-lucide-moon" @click="openClosing">Close the day</UButton>
    <UButton v-if="data?.canAdd" icon="i-lucide-plus" @click="adding = true">Reservation</UButton>
  </PageHeader>
  <p v-if="error && !data" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <template v-else>
    <dl class="mb-4 grid grid-cols-2 gap-3 sm:grid-cols-4">
      <div class="panel p-3"><dt class="text-xs text-quiet">Full</dt><dd class="text-xl font-semibold tabular-nums">{{ full }}%</dd><dd class="mt-1 h-1.5 overflow-hidden rounded-full bg-quiet/15" aria-hidden="true"><div class="h-full rounded-full bg-brand" :style="{ width: `${Math.min(full, 100)}%` }" /></dd></div>
      <div class="panel p-3"><dt class="text-xs text-quiet">Breakfasts</dt><dd class="text-xl font-semibold tabular-nums">{{ data.breakfasts }}</dd><dd class="text-xs text-quiet">in the morning</dd></div>
      <div class="panel p-3"><dt class="text-xs text-quiet">Rooms to clean</dt><dd class="text-xl font-semibold tabular-nums">{{ data.dirty }}</dd><dd class="text-xs"><RouterLink v-if="can('hotel.cleaning.work')" to="/hotel/cleaning" class="link">Cleaning</RouterLink><span v-else class="text-quiet">now</span></dd></div>
      <div class="panel p-3"><dt class="text-xs text-quiet">Out of order</dt><dd class="text-xl font-semibold tabular-nums">{{ data.blocked }}</dd><dd class="text-xs text-quiet">{{ data.closed ? `Closed until ${formatDate(data.closed)}` : 'No day closed yet' }}</dd></div>
    </dl>

    <section v-if="data.requests.length" class="panel mb-4 p-4 text-sm" aria-label="What guests asked for">
      <h2 class="font-semibold">What guests asked for</h2>
      <ul class="mt-2 divide-y divide-line"><li v-for="r in data.requests" :key="r.id" class="flex flex-wrap items-center gap-x-3 gap-y-1 py-2"><span class="w-12 shrink-0 font-medium tabular-nums">{{ r.time ?? '' }}</span><span class="min-w-0 flex-1 basis-48"><RouterLink :to="`/r/hotel.request/${r.id}`" class="link">{{ r.name }}</RouterLink><span class="text-quiet">{{ r.room ? `, room ${r.room}` : '' }}{{ r.person ? `, ${r.person}` : '' }}</span></span><UButton v-if="can('hotel.request.edit')" size="sm" color="neutral" variant="outline" :aria-label="`Done: ${r.name}`" @click="finish(r.id)">Done</UButton></li></ul>
    </section>

    <section class="panel p-4 text-sm" aria-label="Guests">
      <div class="flex flex-wrap items-center gap-3">
        <div role="tablist" aria-label="Which guests" class="flex flex-wrap gap-1"><button v-for="t in tabs" :key="t.key" type="button" role="tab" :aria-selected="tab === t.key" class="rounded-md px-3 py-1.5 font-medium" :class="tab === t.key ? 'bg-brand/10 text-brand' : 'text-quiet hover:bg-quiet/5'" @click="tab = t.key">{{ t.title }} <span class="tabular-nums">{{ t.count }}</span></button></div>
        <input v-model="search" type="search" class="input ml-auto w-full sm:w-56" placeholder="Name, room or number" aria-label="Find a guest">
        <UButton v-if="tab === 'arrivals' && data.canEdit && lists.arrivals.some((g) => g.state === 'BOOKED' && !g.room)" size="sm" color="neutral" variant="outline" icon="i-lucide-wand-sparkles" @click="assign">Give rooms</UButton>
      </div>
      <p v-if="!shown.length" class="mt-4 text-quiet">{{ search ? 'Nobody fits.' : tab === 'arrivals' ? 'Nobody arrives on this day.' : tab === 'departures' ? 'Nobody leaves on this day.' : 'Nobody stays this night.' }}</p>
      <ul v-else class="mt-3 divide-y divide-line">
        <li v-for="g in shown" :key="g.id" class="flex flex-wrap items-start gap-x-4 gap-y-2 py-3" :class="!open[tab](g) && 'opacity-60'">
          <span class="w-14 shrink-0"><span class="block text-base font-semibold tabular-nums">{{ g.roomName ?? '–' }}</span><span v-if="g.roomName && tab === 'arrivals' && g.state !== 'IN_HOUSE'" class="block text-xs" :class="g.clean === 'DIRTY' ? 'text-warning' : 'text-success'">{{ CLEAN[g.clean ?? 'DIRTY'] }}</span></span>
          <span class="min-w-0 flex-1 basis-60">
            <RouterLink :to="`/r/hotel.reservation/${g.id}`" class="link font-medium">{{ g.guest }}</RouterLink><span v-if="g.group" class="text-quiet">, {{ g.group }}</span>
            <span class="block text-xs text-quiet">{{ g.type }}, {{ many(g.adults, 'adult') }}{{ g.children ? `, ${many(g.children, 'child', 'children')}` : '' }}, {{ formatDate(g.arrival) }} to {{ formatDate(g.departure) }}{{ g.plan ? `, ${g.plan}` : '' }}</span>
            <span class="mt-0.5 flex flex-wrap gap-x-3 gap-y-0.5 text-xs">
              <span v-if="late(g)" class="font-medium text-bad">{{ g.state === 'BOOKED' ? 'Should have come' : 'Should have left' }}</span>
              <span v-else-if="g.state === 'IN_HOUSE' && tab === 'arrivals'" class="text-success">Here since {{ formatMoment(g.inAt) }}</span><span v-else-if="g.state === 'OUT'">Left {{ formatMoment(g.outAt) }}</span><span v-else-if="g.state === 'OFFER'" class="text-warning">Only an offer</span>
              <span v-if="g.comesAt && g.state === 'BOOKED'">Comes at {{ g.comesAt }}</span><span v-if="g.registered && g.state === 'BOOKED'" class="text-success">Checked in online</span>
              <span v-if="g.visits" class="text-brand">{{ g.visits === 1 ? 'Was here before' : `Was here ${g.visits} times` }}</span><span v-if="g.doNotDisturb" class="text-warning">Do not disturb</span>
              <span v-if="g.deposit && Number(g.deposit) > Number(g.paid) && g.state === 'BOOKED'" class="text-warning">Deposit of {{ formatMoney(g.deposit) }} not paid</span>
            </span>
            <span v-if="g.wishes || g.note" class="mt-0.5 block text-xs break-words">{{ [g.wishes, g.note].filter(Boolean).join('. ') }}</span>
          </span>
          <span class="flex w-full items-center justify-between gap-4 sm:w-auto"><span class="text-xs text-quiet sm:text-right"><template v-if="Number(g.owes) > 0">To pay<span class="block text-sm font-medium text-ink tabular-nums">{{ formatMoney(g.owes) }}</span></template><template v-else-if="Number(g.owes) < 0">To give back<span class="block text-sm font-medium text-warning tabular-nums">{{ formatMoney(String(-Number(g.owes))) }}</span></template><span v-else class="text-success">Paid</span></span>
          <span v-if="data.canEdit" class="flex gap-2"><UButton v-if="isToday && ['BOOKED', 'OFFER'].includes(g.state) && g.arrival <= today() && tab === 'arrivals'" size="sm" :aria-label="`Check in ${g.guest}`" @click="arriving = g">Check in</UButton><UButton v-else-if="isToday && g.state === 'IN_HOUSE'" size="sm" color="neutral" variant="outline" :aria-label="`Check out ${g.guest}`" @click="leaving = g">Check out</UButton><span v-else class="text-xs text-quiet">{{ STATES[g.state] }}</span></span></span>
        </li>
      </ul>
      <p v-if="can('hotel.request.create')" class="mt-3 border-t border-line pt-3"><RouterLink :to="newWith('hotel.request', { date })" class="link">Write down a request</RouterLink></p>
    </section>
  </template>

  <OfferDialog v-if="adding" :arrival="date < today() ? today() : date" @close="adding = false" />
  <ArriveDialog v-if="arriving" :id="arriving.id" :guest="arriving.guest" :room="arriving.room" :departure="arriving.departure" @close="arriving = null" @done="done('Checked in')" />
  <LeaveDialog v-if="leaving" :id="leaving.id" :guest="leaving.guest" :departure="leaving.departure" :owes="leaving.owes" @close="leaving = null" @done="done('Checked out')" />
  <ModalDialog v-if="closing" :title="`Close ${formatDate(closing.date)}`" @close="closing = null">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="close">
      <p v-if="closing.closed" class="text-quiet">This day was closed already. Closing it again only adds what is missing.</p>
      <p>The night goes on the bill of {{ many(closing.inHouse, 'reservation') }}<template v-if="Number(closing.toCharge) > 0">, {{ formatMoney(closing.toCharge) }} in all</template>, with meals, extras and tax.</p>
      <div v-if="closing.staying.length" class="rounded-md border border-warning bg-warning/10 p-3"><p class="font-medium">Should have left, and are still checked in</p><ul class="mt-1"><li v-for="s in closing.staying" :key="s.id"><RouterLink :to="`/r/hotel.reservation/${s.id}`" class="link">{{ s.guest }}</RouterLink>{{ s.room ? `, room ${s.room}` : '' }}</li></ul></div>
      <div v-if="closing.coming.length" class="rounded-md border border-line p-3"><p class="font-medium">Did not arrive</p><ul class="mt-1"><li v-for="s in closing.coming" :key="s.id"><RouterLink :to="`/r/hotel.reservation/${s.id}`" class="link">{{ s.guest }}</RouterLink>{{ Number(s.fee) ? `, costs ${formatMoney(s.fee)}` : '' }}</li></ul><label class="mt-2 flex items-start gap-2"><input v-model="noShows" type="checkbox" class="mt-0.5"><span>They will not come any more<span class="block text-xs text-quiet">Their rooms are free again. Whether they pay is your choice on each reservation.</span></span></label></div>
      <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end gap-2"><UButton type="button" color="neutral" variant="outline" @click="closing = null">Cancel</UButton><UButton type="submit" :loading="form.busy.value">Close the day</UButton></div>
    </form>
  </ModalDialog>
</template>

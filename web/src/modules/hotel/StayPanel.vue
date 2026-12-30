<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatMoney, today } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt, toast } from '../../core/ui/toast'
import RunningBill from '../accounting/RunningBill.vue'
import ArriveDialog from './ArriveDialog.vue'
import LeaveDialog from './LeaveDialog.vue'
import { many, STATES } from './kit'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface About {
  address: string; nights: { date: string; room: string; board: string }[]; cards: { id: string; name: string; nationality: string | null; checked: boolean; complete: boolean }[]
  visits: { id: string; number: string; arrival: string; departure: string; state: string; room: string | null }[]; stays: number; spent: string; free: unknown[]; fee: string; owes: string; canOverride: boolean
}
const client = useQueryClient()
const { data } = useQuery({ queryKey: computed(() => ['side', 'stay', props.record.id]), queryFn: () => get<About>(`/api/hotel/stays/${props.record.id}`) })
const v = computed(() => props.record.values)
const state = computed(() => String(v.value.state))
const guest = computed(() => String(v.value.guest || props.record.labels.contactId || v.value.number))
const people = computed(() => Number(v.value.adults) + Number(v.value.children ?? 0))
const doing = ref<'arrive' | 'move' | 'leave' | null>(null)
const coming = computed(() => ['OFFER', 'BOOKED'].includes(state.value))
const all = ref(false)
async function done(text: string) { doing.value = null; toast(text); await Promise.all([['record'], ['side'], ['hotel'], ['list']].map((queryKey) => client.invalidateQueries({ queryKey }))) }
async function copy() { if (await attempt(async () => { await navigator.clipboard.writeText(data.value!.address); return true })) toast('Copied') }
</script>

<template>
  <section v-if="data && !record.archived && (coming || state === 'IN_HOUSE') && can('hotel.reservation.edit')" class="panel space-y-3 p-4 text-sm" aria-label="At the desk">
    <h2 class="font-semibold">At the desk</h2>
    <div class="flex flex-wrap gap-2">
      <UButton v-if="coming && String(v.arrival) <= today()" size="sm" icon="i-lucide-key-round" @click="doing = 'arrive'">Check in</UButton>
      <UButton v-if="state === 'IN_HOUSE'" size="sm" icon="i-lucide-log-out" @click="doing = 'leave'">Check out</UButton>
      <UButton size="sm" color="neutral" variant="outline" @click="doing = 'move'">{{ v.roomId ? 'Another room' : 'Choose a room' }}</UButton>
      <UButton v-if="can('hotel.request.create')" size="sm" color="neutral" variant="outline" :to="newWith('hotel.request', { reservationId: record.id, ...(v.roomId ? { roomId: String(v.roomId) } : {}) }, { reservationId: String(v.number), roomId: record.labels.roomId ?? '' })">Request</UButton>
    </div>
    <p v-if="Number(data.fee) > 0 && coming" class="text-xs text-quiet">Cancelling now costs {{ formatMoney(data.fee) }}.</p>
  </section>
  <section v-if="data" class="panel p-4 text-sm" aria-label="Registration cards">
    <h2 class="font-semibold">Registration cards</h2>
    <ul v-if="data.cards.length" class="mt-2 space-y-1.5"><li v-for="c in data.cards" :key="c.id" class="flex items-center gap-1.5"><UIcon :name="c.checked ? 'i-lucide-badge-check' : c.complete ? 'i-lucide-check' : 'i-lucide-circle-dashed'" class="size-4 shrink-0" :class="c.complete ? 'text-success' : 'text-warning'" /><RouterLink :to="`/r/hotel.guest_card/${c.id}`" class="link">{{ c.name }}</RouterLink><span class="text-xs text-quiet">{{ [c.nationality, c.checked ? 'document seen' : c.complete ? null : 'not complete'].filter(Boolean).join(', ') }}</span></li></ul>
    <p v-else class="mt-1 text-quiet">None yet, for {{ many(people, 'person', 'people') }}.</p>
    <RouterLink v-if="data.cards.length < people && can('hotel.guest_card.create') && !['CANCELLED', 'NO_SHOW'].includes(state)" :to="newWith('hotel.guest_card', { reservationId: record.id, ...(data.cards.length ? {} : { name: guest }) }, { reservationId: String(v.number) })" class="link mt-2 inline-block">Fill in a card</RouterLink>
    <p v-if="coming || state === 'IN_HOUSE'" class="mt-3 border-t border-line pt-3">The guest has a page of their own, to check in, pay and ask for things. <button type="button" class="link" @click="copy">Copy its address</button></p>
  </section>
  <section v-if="data?.nights.length" class="panel p-4 text-sm" aria-label="Nights">
    <h2 class="font-semibold">Nights</h2>
    <ul class="mt-2 space-y-1"><li v-for="n in all ? data.nights : data.nights.slice(0, 7)" :key="n.date" class="flex justify-between gap-3"><span>{{ formatDate(n.date) }}</span><span class="tabular-nums">{{ formatMoney(n.room) }}<span v-if="Number(n.board)" class="text-quiet"> + {{ formatMoney(n.board) }} meals</span></span></li></ul>
    <button v-if="data.nights.length > 7" type="button" class="link mt-2" @click="all = !all">{{ all ? 'Show fewer' : `Show all ${data.nights.length}` }}</button>
  </section>
  <RunningBill type="hotel.reservation" :id="record.id" title="Bill" empty="Nothing is charged yet. Each night goes on the bill when the day is closed. You can add things now, such as a taxi or something from the minibar." />
  <section v-if="data && (data.visits.length || data.stays)" class="panel p-4 text-sm" aria-label="Other stays">
    <h2 class="font-semibold">Other stays</h2>
    <p v-if="data.stays" class="mt-1 text-quiet">{{ many(data.stays, 'stay') }} before, for {{ formatMoney(data.spent) }}.</p>
    <ul class="mt-2 space-y-1"><li v-for="s in data.visits" :key="s.id"><RouterLink :to="`/r/hotel.reservation/${s.id}`" class="link">{{ formatDate(s.arrival) }} to {{ formatDate(s.departure) }}</RouterLink><span class="text-quiet">, {{ s.room ? `room ${s.room}, ` : '' }}{{ STATES[s.state]?.toLowerCase() }}</span></li></ul>
  </section>
  <ArriveDialog v-if="doing === 'arrive' || doing === 'move'" :id="record.id" :guest="guest" :room="v.roomId ? String(v.roomId) : null" :departure="String(v.departure)" :move="doing === 'move'" @close="doing = null" @done="done(doing === 'move' ? 'Moved' : 'Checked in')" />
  <LeaveDialog v-if="doing === 'leave' && data" :id="record.id" :guest="guest" :departure="String(v.departure)" :owes="data.owes" @close="doing = null" @done="done('Checked out')" />
</template>

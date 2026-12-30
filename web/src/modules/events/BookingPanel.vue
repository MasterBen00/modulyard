<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoment, formatMoney } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import RunningBill from '../accounting/RunningBill.vue'
import PrintTickets from './PrintTickets.vue'
import { TICKETS, what, type BookingView, type Ticket } from './kit'
import { usePrint } from './print'

/** The tickets of a booking, on paper and on the page of the guest, and how to give them back. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const path = `/api/events/bookings/${props.record.id}`
const { data: b } = useQuery({ queryKey: ['side', 'events.booking', props.record.id], queryFn: () => get<BookingView>(path) })
const refresh = () => Promise.all(['record', 'list', 'side', 'events'].map((k) => client.invalidateQueries({ queryKey: [k] })))
const good = computed(() => b.value?.tickets.filter((t) => t.state === 'VALID' || t.state === 'USED') ?? [])
const base = computed(() => b.value ? `${b.value.address.split('/tickets/')[0]}/pass/${b.value.address.split('/').at(-2)}` : '')
const copy = () => attempt(() => navigator.clipboard.writeText(b.value!.address), 'Copied')
const { printing, print } = usePrint<'tickets' | 'badges'>()
const form = useForm()
const changing = ref<Ticket | null>(null)
const v = ref({ name: '', email: '', seat: '' })
const change = (t: Ticket) => { form.problem.value = ''; form.fields.value = {}; v.value = { name: t.name, email: t.email ?? '', seat: t.seat ?? '' }; changing.value = t }
async function save() {
  const t = changing.value!
  const ok = await form.submit(async () => {
    if (v.value.name.trim() !== t.name || v.value.email.trim() !== (t.email ?? '')) await post(`/api/events/tickets/${t.id}/name`, { name: v.value.name, email: v.value.email.trim() || null })
    if (t.seat && v.value.seat.trim().toUpperCase() !== t.seat) await post(`/api/events/tickets/${t.id}/seat`, { seat: v.value.seat })
  })
  await refresh()
  if (ok) { changing.value = null; toast('Saved') }
}
const cancelling = ref(false)
const c = ref({ keep: '', tell: true })
async function cancel() {
  let hand = '0'
  if (!(await form.submit(async () => { hand = (await post<{ byHand: string }>(`${path}/cancel`, { keep: c.value.keep.trim().replace(',', '.') || null, tell: c.value.tell })).byHand }))) return
  cancelling.value = false
  toast(Number(hand) > 0 ? `Cancelled. Give ${formatMoney(hand)} back by hand.` : 'Cancelled')
  await refresh()
}
</script>

<template>
  <section v-if="b" class="panel space-y-3 p-4 text-sm" aria-label="Tickets of this booking"><h2 class="font-semibold"><RouterLink :to="`/r/events.event/${b.eventId}`" class="link">{{ b.event }}</RouterLink></h2><p class="text-quiet">{{ b.when }}</p>
    <ul class="divide-y divide-line"><li v-for="t in b.tickets" :key="t.id" class="py-2.5"><p class="flex justify-between gap-3"><span class="min-w-0 font-medium break-words" :class="t.state === 'CANCELLED' && 'line-through'">{{ t.name }}</span><RouterLink :to="`/r/events.ticket/${t.id}`" class="link shrink-0 tabular-nums">{{ t.code }}</RouterLink></p><p class="text-quiet">{{ [what(t), t.cameAt && t.state === 'USED' ? `came in ${formatMoment(t.cameAt)}` : TICKETS[t.state]?.toLowerCase()].filter(Boolean).join(', ') }}</p>
      <p v-for="(a, q) in t.answers" :key="q">{{ q }}: {{ a }}</p><button v-if="b.canEdit && (t.state === 'VALID' || t.state === 'HELD')" type="button" class="link" @click="change(t)">Change name{{ t.seat ? ' or seat' : '' }}</button></li></ul>
    <p v-for="(a, q) in b.answers" :key="q">{{ q }}: {{ a }}</p>
    <div class="flex flex-wrap gap-2"><template v-if="good.length && b.state === 'CONFIRMED'"><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-printer" @click="print('tickets')">Print tickets</UButton><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-badge" @click="print('badges')">Print badges</UButton></template><UButton v-if="b.canCancel" size="sm" color="neutral" variant="outline" @click="form.problem.value = ''; form.fields.value = {}; c = { keep: '', tell: true }; cancelling = true">Cancel all of it</UButton></div>
    <div class="border-t border-line pt-3"><h3 class="font-medium">The page of the guest</h3><p class="mt-1 flex flex-wrap gap-x-4 gap-y-1"><a :href="b.address" target="_blank" rel="noopener" class="link">Open</a><button type="button" class="link" @click="copy">Copy the address</button></p></div>
  </section>
  <RunningBill type="events.booking" :id="record.id" title="Payment" empty="The price goes on the bill when the tickets are sold. A payment can be taken now, and sells them." />
  <PrintTickets v-if="b && printing" :kind="printing" :company="b.company" :event="b.event" :when="b.when" :place="b.place" :rules="b.rules" :base :tickets="good" />
  <ModalDialog v-if="changing" title="Change this ticket" @close="changing = null"><form class="space-y-4 text-sm" novalidate @submit.prevent="save"><TextField v-model="v.name" label="Name" required maxlength="200" :error="form.fields.value.name" /><TextField v-model="v.email" type="email" label="Email" maxlength="200" :error="form.fields.value.email" /><p class="text-quiet">With another name or address the ticket gets a new code, and the old one does not work any more.</p><TextField v-if="changing.seat" v-model="v.seat" label="Seat" maxlength="10" :error="form.fields.value.seat" /><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Save</UButton></div></form></ModalDialog>
  <ModalDialog v-if="cancelling && b" title="Cancel this booking" @close="cancelling = false"><form class="space-y-4 text-sm" novalidate @submit.prevent="cancel"><p>All tickets stop working and the places are free again. What was paid by card online goes back by itself.</p><TextField v-if="b.canKeep" v-model="c.keep" label="Keep this much" inputmode="decimal" help="Left empty, everything goes back." :error="form.fields.value.keep" /><label class="flex items-center gap-2"><input v-model="c.tell" type="checkbox">Send them a mail</label><p v-if="form.problem.value && !form.fields.value.keep" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" color="error" :loading="form.busy.value">Cancel the booking</UButton></div></form></ModalDialog>
</template>

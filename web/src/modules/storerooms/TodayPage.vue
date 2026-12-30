<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get, post } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt, toast } from '../../core/ui/toast'
import OrderList from './OrderList.vue'
import { SIZES, STEPS, many, type Desk } from './kit'
import { useRefresh } from './side'

/** What needs somebody today: late payers, people who come and go, boxes to bring, and rounds. */
const { data: d, error } = useQuery({ queryKey: ['storerooms', 'desk'], queryFn: () => get<Desk>('/api/storerooms/desk'), refetchInterval: 60_000 })
const refresh = useRefresh()
const desk = can('storerooms.desk.work')
async function bills() {
  await attempt(async () => { const { contracts } = await post<{ contracts: number }>('/api/storerooms/run'); toast(contracts ? `Bills for ${many(contracts, 'contract')} are on their way` : 'Every contract has its bill for this month') })
  await refresh()
}
async function done(id: string) { if (await attempt(() => post(`/api/storerooms/rounds/${id}/done`, { note: null }), 'Done')) await refresh() }
async function remove(id: string) { if (await attempt(() => post(`/api/storerooms/waiting/${id}/remove`), 'Taken off the list')) await refresh() }
</script>

<template>
  <PageHeader title="Storage today" :note="d ? `${d.taken} of ${many(d.rooms, 'room')} rented` : undefined">
    <UButton v-if="d?.canMoney" color="neutral" variant="outline" icon="i-lucide-receipt-text" @click="bills">Make this month's bills</UButton><UButton v-if="desk" to="/storage/plan" icon="i-lucide-plus">Rent a room</UButton>
  </PageHeader>
  <p v-if="error && !d" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!d" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <div v-else class="grid grid-cols-1 items-start gap-4 text-sm lg:grid-cols-2">
    <section class="panel min-w-0 p-4" aria-label="Late payers"><h2 class="pb-2 font-semibold">Late payers</h2><p v-if="!d.late.length" class="text-quiet">Everybody has paid.</p>
      <ul class="divide-y divide-line"><li v-for="l in d.late" :key="l.contract" class="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1 py-2"><div class="min-w-0"><RouterLink :to="`/r/storerooms.contract/${l.contract}`" class="link font-medium break-words">{{ l.customer }}</RouterLink><p class="text-quiet">{{ l.number }}, {{ many(l.days, 'day') }} late<template v-if="l.phone"> · <a class="link" :href="`tel:${l.phone}`">{{ l.phone }}</a></template></p></div><p class="text-right"><b class="tabular-nums">{{ formatMoney(l.open) }}</b><span v-if="l.step" class="block" :class="l.step === 'REMINDER' ? 'text-warning' : 'text-bad'">{{ STEPS[l.step] }}</span></p></li></ul></section>
    <section class="panel min-w-0 p-4" aria-label="Coming and leaving"><h2 class="pb-2 font-semibold">Coming and leaving</h2><p v-if="!d.moves.length" class="text-quiet">Nobody in the next two weeks.</p>
      <ul class="divide-y divide-line"><li v-for="m in d.moves" :key="m.id" class="flex flex-wrap items-baseline justify-between gap-x-4 py-2"><div class="min-w-0"><RouterLink :to="`/r/storerooms.contract/${m.id}`" class="link font-medium break-words">{{ m.customer }}</RouterLink><p class="text-quiet">Room {{ m.room }}, {{ m.number }}</p></div><p :class="!m.arrives && m.on <= d.today ? 'text-warning' : ''">{{ m.arrives ? 'Comes' : m.on <= d.today ? 'Check the room, left' : 'Leaves' }} {{ formatDate(m.on) }}</p></li></ul></section>
    <section v-if="can('storerooms.store_order.view')" class="panel min-w-0 p-4" aria-label="Boxes to bring or destroy"><h2 class="pb-2 font-semibold">Boxes to bring or destroy</h2><p v-if="!d.orders.length" class="text-quiet">Nothing was asked for.</p><OrderList v-else :orders="d.orders" show-customer /></section>
    <section v-if="can('storerooms.round.view')" class="panel min-w-0 p-4" aria-label="Rounds"><h2 class="pb-2 font-semibold">Rounds</h2><p v-if="!d.tasks.length" class="text-quiet">Nothing to look at this week. Start a round on the page of a <RouterLink to="/r/storerooms.floor" class="link">floor</RouterLink>.</p>
      <ul class="max-h-[28rem] divide-y divide-line overflow-y-auto"><li v-for="t in d.tasks" :key="t.id" class="flex items-center justify-between gap-3 py-2"><div class="min-w-0"><RouterLink :to="`/r/storerooms.round/${t.id}`" class="link font-medium break-words">{{ t.name }}</RouterLink><p :class="t.dueOn < d.today ? 'text-bad' : 'text-quiet'">{{ formatDate(t.dueOn) }}<template v-if="t.note"> · {{ t.note }}</template></p></div><UButton v-if="can('storerooms.floor.work')" size="sm" color="neutral" variant="outline" :aria-label="`Done: ${t.name}`" @click="done(t.id)">Done</UButton></li></ul></section>
    <section v-if="can('storerooms.waiting.view') && d.waiting.length" class="panel min-w-0 p-4" aria-label="Waiting for a room"><h2 class="pb-2 font-semibold">Waiting for a room</h2>
      <ul class="divide-y divide-line"><li v-for="w in d.waiting" :key="w.id" class="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1 py-2"><div class="min-w-0"><b class="font-medium break-words">{{ w.name }}</b><p class="text-quiet break-words">{{ SIZES[w.size] }}, {{ w.house }} · <a class="link" :href="`mailto:${w.email}`">{{ w.email }}</a><template v-if="w.phone"> · <a class="link" :href="`tel:${w.phone}`">{{ w.phone }}</a></template></p></div><p><span v-if="w.offered" class="mr-3 text-success">Told about a room</span><button v-if="desk" type="button" class="link" :aria-label="`Remove ${w.name}`" @click="remove(w.id)">Remove</button></p></li></ul></section>
  </div>
</template>

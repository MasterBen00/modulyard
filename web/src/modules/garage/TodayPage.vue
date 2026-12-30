<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { get, post } from '../../core/api'
import { formatDate, formatMoment, formatMoney, formatNumber, toWallClock } from '../../core/format'
import { listWith } from '../../core/records/address'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import { CHECKS, JOBS, many, type CheckCard, type Slot } from './kit'

/** Which cars stand where today, which owners have to decide, and which of our cars are out. */
interface Today { slots: Slot[]; checks: CheckCard[]; drives: { id: string; number: string; car: string; contact: string; phone: string | null; at: string; late: boolean; state: string }[]; dues: { vehicle: string; car: string; text: string; on: string | null; atMeter: number | null; late: boolean }[]; stored: number; later: number; ready: boolean; canPlan: boolean; canFloor: boolean; canDesk: boolean }
const client = useQueryClient()
const { data: t, error } = useQuery({ queryKey: ['garage', 'today'], queryFn: () => get<Today>('/api/garage/today'), refetchInterval: 60_000 })
const clock = (at: string) => toWallClock(at).slice(11, 16)
const start = () => attempt(async () => { await post('/api/garage/starter'); await client.invalidateQueries() }, 'Ready. Look at the lifts and the sheet, and change what is different for you.')
</script>

<template>
  <PageHeader title="Workshop today"><UButton color="neutral" variant="outline" icon="i-lucide-calendar-range" to="/garage/plan">Plan</UButton><UButton v-if="can('repairs.desk.work')" icon="i-lucide-plus" to="/repairs/new">Take a car in</UButton></PageHeader>
  <p v-if="error && !t" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!t" class="h-96 rounded-xl" aria-label="Loading" />
  <div v-else class="space-y-5 text-sm">
    <section v-if="!t.ready && can('garage.settings.manage')" class="panel flex flex-wrap items-center justify-between gap-3 border-brand p-4" aria-label="Start"><p>Start with two lifts and a sheet with 23 things to check in each car. You can change all of it.</p><UButton @click="start">Add them</UButton></section>
    <div class="grid grid-cols-1 items-start gap-5 lg:grid-cols-2">
      <section class="panel p-4" aria-label="On the lifts"><div class="flex items-baseline justify-between gap-3"><h2 class="text-base font-semibold">On the lifts</h2><span class="text-quiet">{{ many(t.slots.length, 'car') }}</span></div><p v-if="!t.slots.length" class="mt-2 text-quiet">Nothing is planned for today.</p>
        <ul v-else class="mt-2 divide-y divide-line"><li v-for="s in t.slots" :key="s.id" class="flex gap-3 py-2.5"><span class="w-12 shrink-0 font-medium tabular-nums">{{ clock(s.startsAt) }}</span><span class="min-w-0 flex-1"><RouterLink :to="`/r/repairs.job/${s.job}`" class="link font-medium break-words">{{ s.car }}</RouterLink><span class="block break-words">{{ s.problem }}</span><span class="block text-quiet">{{ s.contact }}{{ s.personName ? `, ${s.personName}` : '' }}</span><span v-if="s.waits" class="mt-1 inline-block rounded bg-warning/15 px-1.5">Waits here</span></span><span class="shrink-0 text-quiet">{{ JOBS[s.state] }}</span></li></ul></section>
      <section class="panel p-4" aria-label="Checks"><h2 class="text-base font-semibold">Checks</h2><p v-if="!t.checks.length" class="mt-2 text-quiet">None is open. Start one on the page of a repair.</p>
        <ul v-else class="mt-2 divide-y divide-line"><li v-for="c in t.checks" :key="c.id" class="flex justify-between gap-3 py-2.5"><span class="min-w-0"><RouterLink :to="`/garage/check/${c.id}`" class="link font-medium break-words">{{ c.car }}</RouterLink><span class="block" :class="c.state === 'SENT' ? 'text-warning' : 'text-quiet'">{{ CHECKS[c.state] }}{{ c.sentAt && c.state === 'SENT' ? ` since ${formatMoment(c.sentAt)}` : '' }}</span></span><span class="shrink-0 text-right"><span v-if="c.red" class="block text-bad">{{ c.red }} now</span><span v-if="c.amber" class="block text-warning">{{ c.amber }} soon</span><span v-if="Number(c.offered)" class="block tabular-nums">{{ formatMoney(c.offered) }}</span></span></li></ul></section>
      <section class="panel p-4" aria-label="Our cars"><div class="flex items-baseline justify-between gap-3"><h2 class="text-base font-semibold">Our cars</h2><RouterLink v-if="can('garage.drive.create')" to="/r/garage.drive/new" class="link">Promise a car</RouterLink></div><p v-if="!t.drives.length" class="mt-2 text-quiet">All are here.</p>
        <ul v-else class="mt-2 divide-y divide-line"><li v-for="d in t.drives" :key="d.id" class="flex justify-between gap-3 py-2.5"><span class="min-w-0"><RouterLink :to="`/r/garage.drive/${d.id}`" class="link font-medium break-words">{{ d.car }}</RouterLink><span class="block text-quiet">{{ d.contact }}<a v-if="d.phone" :href="`tel:${d.phone}`" class="link ml-2">{{ d.phone }}</a></span></span><span class="shrink-0 text-right" :class="d.late && 'font-medium text-bad'">{{ d.state === 'OUT' ? 'Back' : 'Goes out' }}<span class="block">{{ formatMoment(d.at) }}</span></span></li></ul></section>
      <section class="panel p-4" aria-label="Due soon"><h2 class="text-base font-semibold">Due soon</h2><p v-if="!t.dues.length" class="mt-2 text-quiet">No car has a day in the next two weeks.</p>
        <ul v-else class="mt-2 divide-y divide-line"><li v-for="(d, i) in t.dues" :key="i" class="flex justify-between gap-3 py-2.5"><span class="min-w-0"><RouterLink :to="`/r/garage.vehicle/${d.vehicle}`" class="link break-words">{{ d.car }}</RouterLink><span class="block text-quiet">{{ d.text }}</span></span><span class="shrink-0 text-right" :class="d.late && 'text-bad'">{{ d.on ? formatDate(d.on) : `At ${formatNumber(d.atMeter)}` }}</span></li></ul></section>
    </div>
    <p class="flex flex-wrap gap-2"><RouterLink v-if="can('garage.tyres.view')" :to="listWith('garage.tyres', [{ field: 'state', operator: 'is', value: 'STORED' }])" class="inline-flex min-h-9 items-center gap-2 rounded-full border border-line px-3.5 hover:border-brand"><b class="tabular-nums">{{ t.stored }}</b>{{ t.stored === 1 ? 'set of tyres is here' : 'sets of tyres are here' }}</RouterLink><RouterLink v-if="can('garage.later.view')" :to="listWith('garage.later', [{ field: 'state', operator: 'is', value: 'OPEN' }])" class="inline-flex min-h-9 items-center gap-2 rounded-full border border-line px-3.5 hover:border-brand"><b class="tabular-nums">{{ t.later }}</b>{{ t.later === 1 ? 'thing was put off' : 'things were put off' }}</RouterLink></p>
  </div>
</template>

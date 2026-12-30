<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { formatMoment, formatMoney } from '../../core/format'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { STATES, type Card } from './kit'

/** The events of the last weeks and all that come, with how full they are. */
const { data: cards, error } = useQuery({ queryKey: ['events', 'cards'], queryFn: () => get<Card[]>('/api/events/events'), refetchInterval: 60_000 })
const over = (c: Card) => new Date(c.endsAt) < new Date()
</script>

<template>
  <PageHeader title="What is on"><UButton v-if="can('events.event.create')" icon="i-lucide-plus" to="/r/events.event/new">New event</UButton></PageHeader>
  <p v-if="error && !cards" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!cards" class="h-72 rounded-xl" aria-label="Loading" />
  <div v-else-if="!cards.length" class="panel p-8 text-center text-sm"><p class="font-medium">No events yet</p><p class="mt-1 text-quiet">Plan the first one: when it is, where, and what a ticket costs.</p></div>
  <ul v-else class="grid grid-cols-1 gap-4 text-sm sm:grid-cols-2 xl:grid-cols-3">
    <li v-for="c in cards" :key="c.id" class="panel flex flex-col p-4"><p class="flex items-start justify-between gap-3"><RouterLink :to="`/r/events.event/${c.id}`" class="link min-w-0 text-base font-semibold break-words">{{ c.name }}</RouterLink><span class="shrink-0 rounded-full border border-line px-2.5 py-0.5 text-xs">{{ c.state === 'OPEN' && over(c) ? 'Over' : STATES[c.state] }}</span></p>
      <p class="mt-1">{{ formatMoment(c.startsAt) }}</p><p v-if="c.place" class="text-quiet">{{ c.place }}</p>
      <div class="mt-auto pt-4"><p class="flex justify-between gap-3"><span>{{ c.sold }}{{ c.most === null ? '' : ` of ${c.most}` }} sold<template v-if="c.held">, {{ c.held }} kept</template></span><span v-if="c.money !== null" class="tabular-nums">{{ formatMoney(c.money) }}</span></p>
        <div v-if="c.most" class="mt-1.5 h-1.5 overflow-hidden rounded-full bg-line"><div class="h-full bg-brand" :style="{ width: `${Math.min(100, (c.sold / c.most) * 100)}%` }" /></div>
        <p v-if="c.waiting || c.came" class="mt-1.5 text-quiet">{{ [c.came ? `${c.came} came in` : '', c.waiting ? `${c.waiting} on the waiting list` : ''].filter(Boolean).join(', ') }}</p>
        <p v-if="c.state !== 'CANCELLED'" class="mt-3 flex flex-wrap gap-2"><UButton v-if="can('events.desk.sell') && !over(c)" size="sm" icon="i-lucide-ticket" :to="`/events/desk/${c.id}`">Sell tickets</UButton><UButton v-if="can('events.door.work')" size="sm" color="neutral" variant="outline" icon="i-lucide-door-open" :to="`/events/door/${c.id}`">Door</UButton></p></div></li>
  </ul>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatDate, formatMoney, formatNumber } from '../../core/format'
import { attempt } from '../../core/ui/toast'
import OfficeDialog from './OfficeDialog.vue'
import { clock, count, isOpen, kinds, useRefresh } from './stops'
import type { Route, Stop } from './types'

/** One driver's day on the board: the stops in order, with times and warnings. */
const props = defineProps<{ route: Route }>()
const emit = defineEmits<{ move: [stop: Stop]; off: [stop: Stop] }>()
const refresh = useRefresh()
const open = computed(() => props.route.stops.filter(isOpen))
const busy = ref(false)
const states = { PLANNED: ['Planned', 'neutral'], RUNNING: ['On the way', 'primary'], DONE: ['Finished', 'success'] } as const
const looks = { OPEN: '', ARRIVED: 'text-brand', DONE: 'text-success', FAILED: 'text-bad' }
const words = { OPEN: '', ARRIVED: 'At the door', DONE: 'Done', FAILED: 'Did not work' }
async function run(work: () => Promise<unknown>, done?: string) {
  busy.value = true
  await attempt(work, done)
  await refresh()
  busy.value = false
}
function shift(stop: Stop, by: number) {
  const ids = open.value.map((s) => s.id)
  const at = ids.indexOf(stop.id)
  ids.splice(at + by, 0, ids.splice(at, 1)[0]!)
  void run(() => post(`/api/delivery/routes/${props.route.id}/order`, { stops: ids }))
}
const shortest = () => run(() => post(`/api/delivery/routes/${props.route.id}/shortest`), 'The stops are in a short order')
const doing = ref<{ stop: Stop | null; kind: 'START' | 'DONE' | 'FAILED' | 'END' } | null>(null)
const more = (s: Stop) => [
  ...(props.route.state === 'RUNNING' ? [[{ label: 'It was done', icon: 'i-lucide-package-check', onSelect: () => (doing.value = { stop: s, kind: 'DONE' }) }, { label: 'It did not work', icon: 'i-lucide-package-x', onSelect: () => (doing.value = { stop: s, kind: 'FAILED' }) }]] : []),
  [{ label: 'Give to another driver', icon: 'i-lucide-user-round-check', onSelect: () => emit('move', s) }, { label: 'Take off the route', icon: 'i-lucide-undo-2', onSelect: () => emit('off', s) }],
]
</script>

<template>
  <section class="panel" :aria-label="`${route.driverName}, ${route.number}`">
    <header class="border-b border-line p-4 text-sm">
      <div class="flex flex-wrap items-center justify-between gap-2"><h3 class="font-semibold">{{ route.driverName }}</h3><UBadge :color="states[route.state][1]" variant="subtle" class="rounded-full">{{ states[route.state][0] }}</UBadge></div>
      <p class="text-quiet"><RouterLink :to="`/r/delivery.route/${route.id}`" class="hover:underline">{{ route.number }}</RouterLink> · {{ route.vehicle ?? 'No vehicle' }} · {{ clock(route.start) }} to {{ clock(route.end) }} · {{ formatNumber(route.km) }} km{{ Number(route.kg) ? ` · ${formatNumber(route.kg)} kg` : '' }}</p>
      <ul v-if="route.warnings.length" class="mt-2 space-y-1"><li v-for="w in route.warnings" :key="w" class="flex gap-1.5"><UIcon name="i-lucide-triangle-alert" class="mt-0.5 size-4 shrink-0 text-warning" />{{ w }}</li></ul>
      <p v-if="route.state === 'PLANNED' && route.acceptedAt" class="mt-2 text-quiet">Accepted at {{ clock(route.acceptedAt) }}.</p>
    </header>
    <p v-if="!route.stops.length" class="p-4 text-sm text-quiet">There is nothing on this route.</p>
    <ol class="divide-y divide-line">
      <li v-for="(s, i) in route.stops" :key="s.id" class="flex gap-3 p-3 text-sm">
        <span class="grid size-6 shrink-0 place-items-center rounded-full bg-raised text-xs font-semibold tabular-nums" :class="looks[s.state]"><UIcon v-if="s.state === 'DONE'" name="i-lucide-check" class="size-3.5" /><UIcon v-else-if="s.state === 'FAILED'" name="i-lucide-x" class="size-3.5" /><template v-else>{{ i + 1 }}</template></span>
        <div class="min-w-0 flex-1">
          <div class="flex justify-between gap-2"><RouterLink :to="`/r/delivery.job/${s.job}`" class="min-w-0 truncate font-medium hover:underline">{{ s.recipient }}</RouterLink><span class="shrink-0 tabular-nums" :title="isOpen(s) ? 'Expected' : 'Arrived'">{{ clock(s.eta) }}</span></div>
          <p class="truncate text-quiet" :title="s.address">{{ s.address }}</p>
          <p class="flex flex-wrap gap-x-2 text-xs text-quiet"><span v-if="words[s.state]" :class="looks[s.state]">{{ words[s.state] }}</span><span v-if="s.kind !== 'DELIVER'" class="font-medium text-ink">{{ kinds[s.kind] }}</span><span v-if="s.window">{{ s.window }}</span><span>{{ count(s.parcels, 'parcel') }}</span><span>{{ formatNumber(s.km) }} km</span><span v-if="Number(s.cashDue)">cash {{ formatMoney(s.cashDue) }}</span></p>
          <p v-for="w in s.warnings" :key="w" class="mt-1 flex gap-1.5 text-xs"><UIcon name="i-lucide-triangle-alert" class="mt-px size-3.5 shrink-0 text-warning" />{{ w }}</p>
        </div>
        <div v-if="isOpen(s)" class="flex shrink-0 items-start">
          <UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-arrow-up" :aria-label="`Move ${s.recipient} up`" :disabled="busy || open[0] === s" @click="shift(s, -1)" /><UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-arrow-down" :aria-label="`Move ${s.recipient} down`" :disabled="busy || open.at(-1) === s" @click="shift(s, 1)" />
          <UDropdownMenu :items="more(s)"><UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-ellipsis-vertical" :aria-label="`More for ${s.recipient}`" /></UDropdownMenu>
        </div>
      </li>
    </ol>
    <footer v-if="route.state !== 'DONE' && route.stops.length" class="flex flex-wrap gap-2 border-t border-line p-3">
      <UButton v-if="open.length > 1" size="sm" color="neutral" variant="outline" icon="i-lucide-wand-sparkles" :loading="busy" @click="shortest">Find a short order</UButton>
      <UButton v-if="route.state === 'PLANNED'" size="sm" color="neutral" variant="ghost" @click="doing = { stop: null, kind: 'START' }">Start for the driver</UButton><UButton v-else size="sm" color="neutral" variant="ghost" @click="doing = { stop: null, kind: 'END' }">Finish for the driver</UButton>
    </footer>
    <p v-if="route.state === 'DONE'" class="border-t border-line p-3 text-xs text-quiet">{{ formatDate(route.date) }}, back at {{ clock(route.end) }}</p>
    <OfficeDialog v-if="doing" :route="route" v-bind="doing" @close="doing = null" />
  </section>
</template>

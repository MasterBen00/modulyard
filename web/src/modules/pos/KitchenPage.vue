<script setup lang="ts">
import { usePageTitle } from '../../core/ui/title'
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatNumber } from '../../core/format'
import { attempt } from '../../core/ui/toast'

interface Dish { id: string; name: string; quantity: string; guest: number | null; note: string | null; done: boolean }
interface Ticket { id: string; station: string | null; order: string; guests: number; course: number | null; state: 'COOKING' | 'READY'; sentAt: string; openedBy: string; note: string | null; dishes: Dish[] }
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const station = computed(() => (route.query.station as string | undefined) ?? '')
const { data, error } = useQuery({
  queryKey: computed(() => ['kitchen', station.value]), refetchInterval: 4000, placeholderData: (old: unknown) => old as never,
  queryFn: () => get<{ stations: { id: string; name: string }[]; tickets: Ticket[] }>(`/api/pos/kitchen${station.value ? `?station=${station.value}` : ''}`),
})
const now = ref(Date.now())
const timer = setInterval(() => (now.value = Date.now()), 10_000)
onBeforeUnmount(() => clearInterval(timer))
const minutes = (t: Ticket) => Math.max(0, Math.floor((now.value - Date.parse(t.sentAt)) / 60_000))
const act = (path: string, body: object) => attempt(async () => { await post(path, body); await client.invalidateQueries({ queryKey: ['kitchen'] }) })
const cooking = computed(() => data.value?.tickets.filter((t) => t.state === 'COOKING') ?? [])
const ready = computed(() => data.value?.tickets.filter((t) => t.state === 'READY') ?? [])
usePageTitle(() => 'Kitchen')
</script>

<template>
  <main class="flex min-h-dvh flex-col bg-page">
    <header class="flex min-h-14 flex-wrap items-center gap-3 border-b border-line bg-panel px-4 py-2">
      <h1 class="flex-1 text-lg font-semibold">Kitchen</h1>
      <select v-if="data?.stations.length" class="input max-w-52" aria-label="Station" :value="station" @change="router.replace({ query: ($event.target as HTMLSelectElement).value ? { station: ($event.target as HTMLSelectElement).value } : {} })"><option value="">All stations</option><option v-for="s in data.stations" :key="s.id" :value="s.id">{{ s.name }}</option></select>
      <UButton color="neutral" variant="ghost" icon="i-lucide-log-out" to="/">Leave</UButton>
    </header>
    <p v-if="error" role="alert" class="bg-bad/10 px-4 py-2 text-sm text-bad">{{ error.message }} What you see may be old.</p>
    <section class="grid flex-1 content-start gap-4 p-4 sm:grid-cols-[repeat(auto-fill,minmax(17rem,1fr))]" aria-label="To make">
      <article v-for="t in cooking" :key="t.id" class="panel flex flex-col overflow-hidden" :aria-label="t.order">
        <header class="flex items-baseline justify-between gap-2 px-4 py-3" :class="minutes(t) >= 20 ? 'bg-bad/15' : minutes(t) >= 10 ? 'bg-warning/15' : 'bg-raised'"><h2 class="min-w-0 truncate text-lg font-semibold">{{ t.order }}</h2><span class="shrink-0 font-medium tabular-nums">{{ minutes(t) }} min</span></header>
        <p class="px-4 pt-2 text-sm text-quiet">{{ [t.course && `Course ${t.course}`, `${t.guests} ${t.guests === 1 ? 'guest' : 'guests'}`, t.openedBy, !station && t.station].filter(Boolean).join(', ') }}</p>
        <p v-if="t.note" class="px-4 pt-1 text-sm font-medium">{{ t.note }}</p>
        <ul class="flex-1 p-2">
          <li v-for="d in t.dishes" :key="d.id"><button type="button" class="flex min-h-12 w-full gap-3 rounded-lg px-2 py-2 text-left hover:bg-raised" :aria-pressed="d.done" @click="act(`/api/pos/kitchen/dishes/${d.id}`, { done: !d.done })">
            <span class="min-w-7 text-lg font-semibold tabular-nums">{{ formatNumber(d.quantity.replace('-', '')) }}</span>
            <span class="min-w-0 flex-1" :class="{ 'text-quiet line-through': d.done }"><span v-if="d.quantity.startsWith('-')" class="font-semibold text-bad">Stop: </span>{{ d.name }}<span v-if="d.guest" class="text-quiet">, guest {{ d.guest }}</span><span v-if="d.note" class="block text-sm font-medium text-warning">{{ d.note }}</span></span>
            <UIcon v-if="d.done" name="i-lucide-check" class="size-5 text-success" />
          </button></li>
        </ul>
        <div class="p-3 pt-0"><UButton size="lg" block @click="act(`/api/pos/kitchen/tickets/${t.id}`, { state: t.dishes.every((d) => d.quantity.startsWith('-')) ? 'SERVED' : 'READY' })">{{ t.dishes.every((d) => d.quantity.startsWith('-')) ? 'Understood' : 'Ready' }}</UButton></div>
      </article>
      <p v-if="data && !cooking.length" class="col-span-full py-20 text-center text-quiet">Nothing to make.</p>
    </section>
    <section v-if="ready.length" class="border-t border-line bg-panel p-4" aria-label="Ready to serve">
      <h2 class="mb-2 font-semibold">Ready to serve</h2>
      <ul class="flex flex-wrap gap-2"><li v-for="t in ready" :key="t.id" class="flex items-center gap-1 rounded-lg border border-line p-1 pl-3 text-sm"><span class="font-medium">{{ t.order }}</span><UButton size="sm" variant="soft" @click="act(`/api/pos/kitchen/tickets/${t.id}`, { state: 'SERVED' })">Served</UButton><UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-undo-2" :aria-label="`${t.order} is not ready`" @click="act(`/api/pos/kitchen/tickets/${t.id}`, { state: 'COOKING' })" /></li></ul>
    </section>
  </main>
</template>

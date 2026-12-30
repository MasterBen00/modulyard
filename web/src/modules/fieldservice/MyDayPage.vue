<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatDate, today, toWallClock } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import PlaceMap from '../../core/ui/PlaceMap.vue'
import { LOOKS, STATES, dayAfter, many, time, wayTo, type Card } from './kit'

/** The visits of whoever is signed in, in the order they drive. Made for a phone. */
const day = ref(today())
const { data: d, error } = useQuery({ queryKey: computed(() => ['fieldservice', 'day', day.value]), queryFn: () => get<{ day: string; worker: string | null; visits: Card[] }>(`/api/fieldservice/day?day=${day.value}`), refetchInterval: 60_000, placeholderData: keepPreviousData })
const dots = computed(() => (d.value?.visits ?? []).filter((c) => c.lat !== null && c.lng !== null).map((c) => ({ lat: Number(c.lat), lng: Number(c.lng), title: c.site })))
const call = (p: string) => `tel:${p.replace(/[^+\d]/g, '')}`
</script>

<template>
  <PageHeader title="My visits" :note="d?.worker ? `${many(d.visits.length, 'visit')} on ${formatDate(d.day)}` : undefined" />
  <div class="max-w-2xl space-y-4 text-sm">
    <div class="flex items-center gap-1"><UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Day before" class="min-h-11" @click="day = dayAfter(day, -1)" /><input v-model="day" type="date" class="input min-h-11 w-40" aria-label="Day" required><UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Day after" class="min-h-11" @click="day = dayAfter(day, 1)" /><UButton v-if="day !== today()" color="neutral" variant="ghost" class="min-h-11" @click="day = today()">Today</UButton></div>
    <p v-if="error && !d" role="alert" class="text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!d" class="h-64 rounded-xl" aria-label="Loading" />
    <p v-else-if="!d.worker" class="panel p-5">You are not in the list of technicians. Whoever plans the visits can add you under Technicians.</p>
    <p v-else-if="!d.visits.length" class="panel p-5">Nothing is planned for you on this day.</p>
    <template v-else>
      <ol class="space-y-3"><li v-for="c in d.visits" :key="c.id"><article class="panel overflow-hidden border-l-4" :class="LOOKS[c.state]?.split(' ')[0]" :aria-label="`${c.number}, ${c.site}`">
        <RouterLink :to="`/fieldservice/visit/${c.id}`" class="block p-4 hover:bg-canvas"><span class="flex items-start justify-between gap-3"><span class="text-base font-semibold">{{ toWallClock(c.startsAt).slice(11) }} {{ c.site }}</span><span class="shrink-0 rounded-full bg-canvas px-2 py-0.5 text-xs" :class="c.late && 'text-bad'">{{ c.late ? 'Late' : STATES[c.state] }}</span></span><span class="mt-1 block">{{ c.kind }}, {{ time(c.minutes) }}</span><span v-if="c.problem" class="block text-quiet">{{ c.problem }}</span><span v-if="c.address" class="mt-1 block">{{ c.address }}</span><span v-if="c.access" class="mt-1 flex items-start gap-1.5"><UIcon name="i-lucide-key-round" class="mt-0.5 size-4 shrink-0 text-quiet" />{{ c.access }}</span></RouterLink>
        <div class="flex divide-x divide-line border-t border-line"><a v-if="wayTo(c)" :href="wayTo(c)!" target="_blank" rel="noopener" class="flex min-h-11 flex-1 items-center justify-center gap-2 hover:bg-canvas"><UIcon name="i-lucide-navigation" class="size-4" />The way</a><a v-if="c.phone" :href="call(c.phone)" class="flex min-h-11 flex-1 items-center justify-center gap-2 hover:bg-canvas"><UIcon name="i-lucide-phone" class="size-4" />Call</a><RouterLink :to="`/fieldservice/visit/${c.id}`" class="flex min-h-11 flex-1 items-center justify-center gap-2 font-medium text-brand hover:bg-canvas">Open</RouterLink></div>
      </article></li></ol>
      <section v-if="dots.length > 1" class="panel overflow-hidden" aria-label="Map of the day"><PlaceMap :dots="dots" :height="260" label="Visits of this day" /></section>
    </template>
  </div>
</template>

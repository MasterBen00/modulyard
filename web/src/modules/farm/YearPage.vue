<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, type ComponentPublicInstance } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get } from '../../core/api'
import { formatDate, formatMoment, formatNumber, today } from '../../core/format'
import { newWith } from '../../core/records/types'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { PLACES, STATES, rows, span, type Bar } from './kit'

/** Every field through the year: what grows there and when, and what is free. */
interface Place { id: string; name: string; kind: string; area: string; free: string; watered: boolean; closedUntil: string | null; plantings: Bar[]; animals: string[] }
const route = useRoute()
const router = useRouter()
const year = computed(() => Number(route.query.year) || Number(today().slice(0, 4)))
const { data: m, error } = useQuery({ queryKey: computed(() => ['farm', 'map', year.value]), queryFn: () => get<{ year: number; areaUnit: string; places: Place[] }>(`/api/farm/map?year=${year.value}`) })
const go = (n: number) => router.replace({ query: { year: String(year.value + n) } })
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']
const LOOKS: Record<string, string> = { PLANNED: 'border-dashed border-brand bg-transparent', GROWING: 'border-success bg-success/20', HARVEST: 'border-warning bg-warning/25', DONE: 'border-line bg-(--ui-bg-elevated)' }
/** What still grows or is still being harvested is there at least until today. */
const end = (b: Bar) => (b.to && ['GROWING', 'HARVEST'].includes(b.state) && b.to < today() ? today() : b.to)
const now = computed(() => (year.value === Number(today().slice(0, 4)) ? span(today(), today(), year.value).left : null))
/** A phone shows half a year. It starts where today is. */
function toToday(e: Element | ComponentPublicInstance | null) { if (e instanceof HTMLElement && now.value !== null && !e.dataset.seen) { e.dataset.seen = 'yes'; e.scrollLeft = (e.scrollWidth * now.value) / 100 - e.clientWidth / 2 } }
</script>

<template>
  <PageHeader title="Fields through the year"><UButton v-if="can('farm.planting.create')" icon="i-lucide-plus" to="/r/farm.planting/new">Plan a planting</UButton></PageHeader>
  <div class="mb-4 flex items-center gap-2 text-sm"><UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Year before" @click="go(-1)" /><b class="w-14 text-center text-base tabular-nums">{{ year }}</b><UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Year after" @click="go(1)" /></div>
  <p v-if="error && !m" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!m" class="h-96 rounded-xl" aria-label="Loading" />
  <p v-else-if="!m.places.length" class="panel p-6 text-sm">There is no field yet. <RouterLink v-if="can('farm.field.create')" to="/r/farm.field/new" class="link">Add your first field</RouterLink></p>
  <div v-else class="space-y-4 text-sm">
    <section v-for="p in m.places" :key="p.id" class="panel p-4" :aria-label="p.name">
      <div class="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1"><h2 class="text-base font-semibold"><RouterLink :to="`/r/farm.field/${p.id}`" class="hover:underline">{{ p.name }}</RouterLink></h2><span class="text-quiet">{{ PLACES[p.kind] }}, {{ formatNumber(p.area) }} {{ m.areaUnit }}{{ ['BARN', 'POND'].includes(p.kind) ? '' : `, ${formatNumber(p.free)} ${m.areaUnit} free today` }}</span></div>
      <p v-if="p.animals.length">{{ p.animals.join(', ') }}</p><p v-if="p.closedUntil" class="text-warning">Do not go in until {{ formatMoment(p.closedUntil) }}</p>
      <div v-if="p.plantings.length || !['BARN', 'POND'].includes(p.kind)" :ref="toToday" class="mt-3 overflow-x-auto" tabindex="0" :aria-label="`${p.name}, months`" role="group"><div class="relative min-w-[640px]"><div class="flex border-b border-line pb-1 text-xs text-quiet" aria-hidden="true"><span v-for="n in MONTHS" :key="n" class="flex-1">{{ n }}</span></div>
        <div v-if="now !== null" class="absolute top-5 bottom-0 w-0.5 bg-(--ui-error)" :style="{ left: `${now}%` }" aria-hidden="true" />
        <div v-for="(r, i) in rows(p.plantings.map((b) => ({ ...b, to: end(b) })))" :key="i" class="relative mt-1.5 h-11"><RouterLink v-for="b in r" :key="b.id" :to="`/r/farm.planting/${b.id}`" class="absolute inset-y-0 overflow-hidden rounded-md border px-2 py-0.5 text-xs leading-tight hover:border-brand" :class="LOOKS[b.state]" :style="{ left: `${span(b.from, b.to, year).left}%`, width: `${span(b.from, b.to, year).width}%` }" :title="`${b.crop}, ${formatDate(b.from)}${b.to ? ` to ${formatDate(b.to)}` : ''}`"><b class="block truncate">{{ b.crop }}</b><span class="block truncate">{{ formatNumber(b.area) }} {{ m.areaUnit }}, {{ STATES[b.state]?.toLowerCase() }}</span></RouterLink></div>
        <p v-if="!p.plantings.length" class="py-3 text-quiet">Nothing is planned this year. <RouterLink v-if="can('farm.planting.create')" :to="newWith('farm.planting', { fieldId: p.id }, { fieldId: p.name })" class="link">Plan a planting</RouterLink></p></div></div>
    </section>
  </div>
</template>

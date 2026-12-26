<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get } from '../../core/api'
import { listWith } from '../../core/records/address'
import PageHeader from '../../core/ui/PageHeader.vue'
import { levelLook, levels } from './kit'

interface Cell { chance: number; effect: number; level: string; count: number }
const route = useRoute()
const router = useRouter()
const before = computed(() => route.query.before === '1')
const { data, error } = useQuery({ queryKey: computed(() => ['side', 'risk.map', before.value]), queryFn: () => get<{ cells: Cell[]; mediumFrom: number; highFrom: number; extremeFrom: number }>(`/api/risk/map?before=${before.value}`) })
const rows = computed(() => [5, 4, 3, 2, 1].map((effect) => ({ effect, cells: data.value?.cells.filter((c) => c.effect === effect) ?? [] })))
const words = { 1: 'Small', 2: 'Minor', 3: 'Serious', 4: 'Very serious', 5: 'Disaster' } as Record<number, string>
const open = (c: Cell) => listWith('risk.risk', [{ field: before.value ? 'chance' : 'chanceNow', operator: 'is', value: String(c.chance) }, { field: before.value ? 'effect' : 'effectNow', operator: 'is', value: String(c.effect) }])
const ranges = computed(() => data.value && [['LOW', 1, data.value.mediumFrom - 1], ['MEDIUM', data.value.mediumFrom, data.value.highFrom - 1], ['HIGH', data.value.highFrom, data.value.extremeFrom - 1], ['EXTREME', data.value.extremeFrom, 25]] as [string, number, number][])
</script>

<template>
  <PageHeader title="Risk map" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <div v-else-if="data" class="panel max-w-3xl p-4 sm:p-6">
    <div class="mb-4 inline-flex gap-1 rounded-lg border border-line p-1" role="group" aria-label="Which scores"><button v-for="[value, title] in [[false, 'With controls'], [true, 'Before controls']] as const" :key="title" type="button" class="min-h-9 rounded-md px-3 text-sm" :class="before === value ? 'bg-brand/10 font-medium text-brand' : 'text-quiet'" :aria-pressed="before === value" @click="router.replace({ query: value ? { before: '1' } : {} })">{{ title }}</button></div>
    <table class="w-full table-fixed border-separate border-spacing-1 text-center text-sm">
      <caption class="sr-only">How many risks there are for each chance and effect</caption>
      <tbody><tr v-for="row in rows" :key="row.effect"><th scope="row" class="w-1/5 pr-1 text-left text-xs font-medium break-words sm:text-sm">{{ row.effect }} {{ words[row.effect] }}</th>
        <td v-for="c in row.cells" :key="c.chance" class="h-14 rounded-md sm:h-16" :class="levelLook[c.level]"><RouterLink v-if="c.count" :to="open(c)" class="grid size-full place-items-center rounded-md text-lg font-semibold tabular-nums hover:underline" :aria-label="`${c.count} with chance ${c.chance} and effect ${c.effect}, ${levels[c.level]}`">{{ c.count }}</RouterLink><span v-else class="sr-only">0</span></td></tr></tbody>
      <tfoot><tr><td class="text-left text-xs text-quiet">Effect ↑ Chance →</td><th v-for="n in 5" :key="n" scope="col" class="text-xs font-medium sm:text-sm">{{ n }}<span class="hidden sm:inline">{{ n === 1 ? ' Rare' : n === 5 ? ' Almost sure' : '' }}</span></th></tr></tfoot>
    </table>
    <ul class="mt-4 flex flex-wrap gap-x-4 gap-y-2 text-sm text-quiet"><li v-for="[level, from, to] in ranges" :key="level" class="flex items-center gap-2"><span class="size-4 rounded" :class="levelLook[level]" />{{ levels[level] }}, {{ from }} to {{ to }}</li></ul>
  </div>
</template>

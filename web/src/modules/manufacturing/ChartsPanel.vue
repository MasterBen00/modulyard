<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Point { check: string; number: string; date: string; value: string; odd: string | null }
interface Chart { question: string; least: string | null; most: string | null; middle: string | null; from: string | null; to: string | null; capability: string | null; points: Point[] }
const { data } = useQuery({ queryKey: computed(() => ['manufacturing', 'charts', props.record.id]), queryFn: () => get<Chart[]>(`/api/manufacturing/quality-plans/${props.record.id}/charts`) })
const [W, H] = [600, 160]
const shown = computed(() => (data.value ?? []).filter((c) => c.points.length).map((c) => {
  const all = [...c.points.map((p) => p.value), c.from, c.to, c.least, c.most].filter((x) => x !== null).map(Number)
  const [low, high] = [Math.min(...all), Math.max(...all)]
  const room = (high - low || 1) * 0.08
  const y = (v: string | number) => H - ((Number(v) - low + room) / (high - low + 2 * room)) * H
  const x = (i: number) => (c.points.length === 1 ? W / 2 : 8 + (i / (c.points.length - 1)) * (W - 16))
  return { ...c, y, x, line: c.points.map((p, i) => `${i ? 'L' : 'M'}${x(i).toFixed(1)} ${y(p.value).toFixed(1)}`).join(''), odd: c.points.filter((p) => p.odd).reverse() }
}))
</script>

<template>
  <section v-if="shown.length" class="panel space-y-5 p-4 text-sm" aria-label="Measured values">
    <h2 class="font-semibold">Measured values</h2>
    <div v-for="c in shown" :key="c.question" class="space-y-2">
      <h3 class="font-medium">{{ c.question }}</h3>
      <svg :viewBox="`0 0 ${W} ${H}`" class="w-full" role="img" :aria-label="`The last ${c.points.length} values of ${c.question}, ${c.odd.length} stand out`">
        <rect v-if="c.from !== null" x="0" :width="W" :y="c.y(c.to!)" :height="Math.max(0, c.y(c.from) - c.y(c.to!))" class="fill-brand/8" />
        <line v-if="c.middle !== null" x1="0" :x2="W" :y1="c.y(c.middle)" :y2="c.y(c.middle)" class="stroke-line" />
        <line v-for="limit in [c.least, c.most].filter((l) => l !== null)" :key="limit!" x1="0" :x2="W" :y1="c.y(limit!)" :y2="c.y(limit!)" class="stroke-bad" stroke-dasharray="5 4" />
        <path :d="c.line" class="fill-none stroke-brand" stroke-width="2" stroke-linejoin="round" />
        <circle v-for="(p, i) in c.points" :key="p.check" :cx="c.x(i)" :cy="c.y(p.value)" :r="p.odd ? 5 : 4" :class="p.odd ? 'fill-bad' : 'fill-brand'" class="stroke-panel" stroke-width="2"><title>{{ p.number }}, {{ formatDate(p.date) }}: {{ formatNumber(p.value) }}{{ p.odd ? `. ${p.odd}` : '' }}</title></circle>
      </svg>
      <p v-if="c.middle === null" class="text-quiet">After 8 checks this also shows the usual range.</p>
      <p v-else class="text-quiet">Usually {{ formatNumber(c.from) }} to {{ formatNumber(c.to) }}, the shaded part. The dashed lines are your limits.<template v-if="c.capability !== null"> Fit between the limits (Cpk) {{ formatNumber(c.capability) }}{{ Number(c.capability) >= 1.33 ? ', which is good' : Number(c.capability) >= 1 ? ', which is tight' : ', so bad pieces are to be expected' }}.</template></p>
      <ul v-if="c.odd.length" class="space-y-1"><li v-for="p in c.odd.slice(0, 5)" :key="p.check"><RouterLink :to="`/r/manufacturing.quality_check/${p.check}`" class="link">{{ p.number }}</RouterLink>, {{ formatNumber(p.value) }}: {{ p.odd!.toLowerCase() }}</li></ul>
    </div>
  </section>
</template>

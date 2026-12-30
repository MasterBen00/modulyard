<script setup lang="ts">
import { computed, ref } from 'vue'
import { formatDate, formatNumber } from '../../core/format'

/** One line over time, with its first and last value written out, a value under the finger, and the numbers as a table. */
const props = defineProps<{ title: string; unit?: string; points: { date: string; value: number; note?: string }[] }>()
const W = 320
const H = 120
const at = ref<number | null>(null)
const time = (d: string) => Date.parse(`${d}T12:00:00Z`)
const low = computed(() => Math.min(...props.points.map((p) => p.value)))
const high = computed(() => Math.max(...props.points.map((p) => p.value)))
const dots = computed(() => {
  const first = time(props.points[0]!.date)
  const span = time(props.points.at(-1)!.date) - first || 1
  const room = high.value - low.value || 1
  return props.points.map((p) => ({ ...p, x: props.points.length === 1 ? W / 2 : 8 + ((time(p.date) - first) / span) * (W - 16), y: H - 12 - ((p.value - low.value) / room) * (H - 28) }))
})
const shown = computed(() => dots.value[at.value ?? dots.value.length - 1]!)
const text = (n: number) => `${formatNumber(n)}${props.unit ? ` ${props.unit}` : ''}`
function near(e: PointerEvent) {
  const box = (e.currentTarget as SVGElement).getBoundingClientRect()
  const x = ((e.clientX - box.left) / box.width) * W
  at.value = dots.value.reduce((best, d, i) => (Math.abs(d.x - x) < Math.abs(dots.value[best]!.x - x) ? i : best), 0)
}
</script>

<template>
  <figure v-if="points.length" class="text-sm">
    <figcaption class="flex items-baseline justify-between gap-2"><span class="font-medium">{{ title }}</span><span class="text-xs text-quiet" aria-live="polite">{{ formatDate(shown.date) }}: <strong class="text-ink">{{ shown.note ?? text(shown.value) }}</strong></span></figcaption>
    <svg :viewBox="`0 0 ${W} ${H}`" class="mt-2 w-full touch-pan-y text-brand" role="img" :aria-label="`${title}: from ${text(points[0]!.value)} to ${text(points.at(-1)!.value)}`" @pointermove="near" @pointerdown="near" @pointerleave="at = null">
      <line x1="0" :x2="W" :y1="H - 12" :y2="H - 12" class="stroke-line" /><line x1="0" :x2="W" y1="16" y2="16" class="stroke-line" stroke-dasharray="2 4" />
      <polyline v-if="dots.length > 1" :points="dots.map((d) => `${d.x},${d.y}`).join(' ')" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round" stroke-linecap="round" />
      <line v-if="at !== null" :x1="shown.x" :x2="shown.x" y1="8" :y2="H - 12" stroke="currentColor" stroke-opacity=".35" />
      <circle :cx="shown.x" :cy="shown.y" r="4.5" fill="currentColor" class="stroke-panel" stroke-width="2" />
    </svg>
    <div class="flex justify-between text-xs text-quiet"><span>{{ formatDate(points[0]!.date) }}: {{ text(points[0]!.value) }}</span><span v-if="points.length > 1">Lowest {{ text(low) }}, highest {{ text(high) }}</span></div>
    <details v-if="points.length > 1" class="mt-1 text-xs"><summary class="cursor-pointer text-quiet">All numbers</summary><ul class="mt-1 max-h-48 overflow-y-auto"><li v-for="p in [...points].reverse()" :key="p.date" class="flex justify-between gap-2 border-t border-line py-1"><span>{{ formatDate(p.date) }}</span><span class="tabular-nums">{{ p.note ?? text(p.value) }}</span></li></ul></details>
  </figure>
</template>

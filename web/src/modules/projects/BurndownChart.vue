<script setup lang="ts">
import { computed, ref } from 'vue'
import { formatDate, formatNumber } from '../../core/format'
import { shortDay } from './days'

/** Points left at the end of each day, beside the straight way to nothing. */
const props = defineProps<{ name: string; total: number; days: { day: string; left: number | null }[] }>()
const W = 360, H = 160, L = 34, R = 8, T = 8, B = 22
// Day by day from the start (all of it left) to the last day (nothing left).
const x = (i: number) => L + ((W - L - R) * i) / Math.max(1, props.days.length)
const y = (v: number) => T + (H - T - B) * (1 - v / Math.max(1, props.total))
const known = computed(() => props.days.filter((d) => d.left !== null))
const line = computed(() => `M${x(0)} ${y(props.total)}` + known.value.map((d, i) => `L${x(i + 1).toFixed(1)} ${y(d.left!).toFixed(1)}`).join(''))
const marks = computed(() => { const step = Math.ceil(props.days.length / 5); return props.days.map((d, i) => ({ ...d, i })).filter((d) => d.i % step === 0) })
const left = computed(() => known.value.at(-1)?.left ?? props.total)
/** How far the line is above the straight way. */
const behind = computed(() => Math.round(left.value - props.total * (1 - known.value.length / Math.max(1, props.days.length))))
const at = ref<number | null>(null)
const here = computed(() => (at.value === null ? undefined : known.value[at.value]))
function follow(e: PointerEvent) {
  const box = (e.currentTarget as SVGElement).getBoundingClientRect()
  at.value = Math.min(known.value.length - 1, Math.max(0, Math.round((((e.clientX - box.left) / box.width) * W - L) / ((W - L - R) / props.days.length)) - 1))
}
</script>

<template>
  <div>
    <p class="text-sm">
      <template v-if="here"><strong>{{ formatNumber(here.left!) }}</strong> of {{ formatNumber(total) }} points left on {{ formatDate(here.day) }}</template>
      <template v-else><strong>{{ formatNumber(left) }}</strong> of {{ formatNumber(total) }} points left<span v-if="known.length && behind > 0" class="text-bad">, {{ formatNumber(behind) }} behind</span><span v-else-if="known.length && left" class="text-success">, on time</span></template>
    </p>
    <svg :viewBox="`0 0 ${W} ${H}`" class="mt-2 w-full max-w-2xl touch-pan-y" role="img" :aria-label="`Points left in ${name}, day by day`" @pointermove="follow" @pointerleave="at = null">
      <g v-for="v in [0, total / 2, total]" :key="v"><line :x1="L" :x2="W - R" :y1="y(v)" :y2="y(v)" class="stroke-line" /><text :x="L - 6" :y="y(v) + 4" text-anchor="end" class="fill-quiet text-[11px]">{{ formatNumber(Math.round(v)) }}</text></g>
      <text v-for="d in marks" :key="d.day" :x="x(d.i + 0.5)" :y="H - 6" text-anchor="middle" class="fill-quiet text-[11px]">{{ shortDay(d.day) }}</text>
      <line :x1="x(0)" :y1="y(total)" :x2="x(days.length)" :y2="y(0)" class="stroke-(--ui-border-inverted)/40" stroke-dasharray="4 4" />
      <path :d="line" class="fill-none stroke-brand" stroke-width="2" stroke-linejoin="round" />
      <circle v-if="known.length" :cx="x((at ?? known.length - 1) + 1)" :cy="y((here ?? known.at(-1)!).left!)" r="4.5" class="fill-brand stroke-panel" stroke-width="2" />
    </svg>
    <p class="mt-1 text-xs text-quiet">The dashed line is the straight way to the end.</p>
  </div>
</template>

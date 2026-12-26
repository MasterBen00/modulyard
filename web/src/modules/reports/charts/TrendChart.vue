<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { formatShort } from '../../../core/format'
import { fitting, ticks } from './scale'

/** One figure over time, with the period before it in grey. Move along it with the mouse or the arrow keys. */
const props = defineProps<{ points: { label: string; long: string; value: number | null; before: number | null; beforeLong: string }[]; look: 'LINE' | 'BAR'; name: string; show: (value: number | null) => string }>()

const box = ref<HTMLElement>()
const width = ref(480)
const height = ref(200)
let observer: ResizeObserver
onMounted(() => {
  observer = new ResizeObserver(([entry]) => { width.value = entry!.contentRect.width; height.value = Math.max(120, entry!.contentRect.height) })
  observer.observe(box.value!)
})
onBeforeUnmount(() => observer.disconnect())

const TOP = 8, BOTTOM = 22, RIGHT = 8
const axis = computed(() => ticks(props.points.flatMap((p) => [p.value ?? 0, p.before ?? 0]), height.value < 170 ? 3 : 4))
const left = computed(() => Math.max(...axis.value.map((t) => formatShort(t).length)) * 7 + 12)
const band = computed(() => (width.value - left.value - RIGHT) / Math.max(1, props.points.length))
const x = (i: number) => left.value + band.value * (i + 0.5)
const y = (v: number) => { const low = axis.value[0]!, high = axis.value.at(-1)!; return TOP + (1 - (v - low) / (high - low)) * (height.value - TOP - BOTTOM) }
const line = (pick: 'value' | 'before') => {
  let path = '', open = false
  props.points.forEach((p, i) => { const v = p[pick]; if (v === null) { open = false; return } path += `${open ? 'L' : 'M'}${x(i).toFixed(1)} ${y(v).toFixed(1)}`; open = true })
  return path
}
const thick = computed(() => Math.min(24, Math.max(2, band.value * 0.62)))
/** Rounded at the end of the data, square on the zero line. */
function bar(i: number, v: number) {
  const a = x(i) - thick.value / 2, b = a + thick.value, zero = y(0), end = y(v)
  const r = Math.min(4, thick.value / 2, Math.abs(zero - end)), d = end < zero ? r : -r
  return `M${a} ${zero}V${end + d}Q${a} ${end} ${a + r} ${end}H${b - r}Q${b} ${end} ${b} ${end + d}V${zero}Z`
}
const labels = computed(() => fitting(props.points.length, width.value - left.value, Math.max(...props.points.map((p) => p.label.length), 1) * 7 + 14))
const compared = computed(() => props.points.some((p) => p.before))
const lastOne = computed(() => props.points.findLastIndex((p) => p.value !== null))

const at = ref<number | null>(null)
const here = computed(() => (at.value === null ? null : props.points[at.value] ?? null))
function follow(event: PointerEvent) {
  const place = event.clientX - box.value!.getBoundingClientRect().left
  at.value = Math.min(props.points.length - 1, Math.max(0, Math.floor((place - left.value) / band.value)))
}
function step(event: KeyboardEvent) {
  const by = { ArrowLeft: -1, ArrowRight: 1 }[event.key]
  if (event.key === 'Escape') at.value = null
  if (!by) return
  event.preventDefault()
  at.value = Math.min(props.points.length - 1, Math.max(0, (at.value ?? (by > 0 ? -1 : props.points.length)) + by))
}
</script>

<template>
  <div class="flex h-full flex-col">
    <p v-if="compared" class="mb-1 flex flex-wrap gap-x-4 text-xs text-quiet">
      <span class="inline-flex items-center gap-1.5"><span class="bg-brand" :class="look === 'BAR' ? 'size-2.5 rounded-xs' : 'h-0.5 w-4'" />Now</span>
      <span class="inline-flex items-center gap-1.5"><span class="h-0.5 w-4 bg-(--ui-border-inverted)/35" />Before</span>
    </p>
    <div ref="box" class="relative min-h-0 flex-1 rounded-md" tabindex="0" role="group" :aria-label="`${name}. Use the left and right arrows to hear each value.`" @pointermove="follow" @pointerleave="at = null" @keydown="step" @blur="at = null">
      <svg class="absolute inset-0 size-full overflow-visible" aria-hidden="true">
        <g v-for="t in axis" :key="t">
          <line :x1="left" :x2="width - RIGHT" :y1="y(t)" :y2="y(t)" :class="t === 0 ? 'stroke-edge' : 'stroke-line'" stroke-width="1" />
          <text :x="left - 8" :y="y(t) + 4" text-anchor="end" class="fill-quiet text-[11px] tabular-nums">{{ formatShort(t) }}</text>
        </g>
        <text v-for="i in labels" :key="i" :x="i === points.length - 1 && points.length > 1 ? Math.min(x(i), width - points[i]!.label.length * 3) : x(i)" :y="height - 5" text-anchor="middle" class="fill-quiet text-[11px]">{{ points[i]!.label }}</text>
        <template v-if="look === 'BAR'"><path v-for="(p, i) in points" :key="i" :d="p.value ? bar(i, p.value) : ''" class="fill-brand" :class="at !== null && at !== i && 'opacity-45'" /></template>
        <path v-if="compared" :d="line('before')" fill="none" class="stroke-(--ui-border-inverted)/35" stroke-width="2" stroke-linejoin="round" stroke-linecap="round" />
        <template v-if="look === 'LINE'">
          <path :d="line('value')" fill="none" class="stroke-brand" stroke-width="2" stroke-linejoin="round" stroke-linecap="round" />
          <circle v-if="lastOne >= 0" :cx="x(lastOne)" :cy="y(points[lastOne]!.value!)" r="4" class="fill-brand stroke-panel" stroke-width="2" />
          <template v-if="here"><line :x1="x(at!)" :x2="x(at!)" :y1="TOP" :y2="height - BOTTOM" class="stroke-edge" stroke-width="1" /><circle v-if="here.value !== null" :cx="x(at!)" :cy="y(here.value)" r="5" class="fill-brand stroke-panel" stroke-width="2" /></template>
        </template>
      </svg>
      <div v-if="here" class="pointer-events-none absolute top-0 z-10 rounded-lg border border-line bg-panel px-3 py-2 text-xs whitespace-nowrap shadow-lg" :style="x(at!) > width / 2 ? { right: `${width - x(at!) + 10}px` } : { left: `${x(at!) + 10}px` }" role="status">
        <p class="text-quiet">{{ here.long }}</p><p class="text-sm font-semibold">{{ show(here.value) }}</p>
        <p v-if="here.before !== null" class="mt-1 text-quiet"><span class="font-medium text-ink">{{ show(here.before) }}</span> {{ here.beforeLong }}</p>
      </div>
    </div>
  </div>
</template>

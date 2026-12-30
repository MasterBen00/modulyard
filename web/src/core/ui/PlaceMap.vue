<script setup lang="ts" generic="T extends Dot & { title: string }">
import { useQuery } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { get } from '../api'
import { formatNumber } from '../format'
import { across, around, CLOSEST, down, latAt, lngAt, scale, tiles, together, type Dot, type Middle } from './map'

/** Places on a map. Streets come through our own server, when whoever runs the app chose a service for them. */
const props = withDefaults(defineProps<{ dots: T[]; height?: number; label?: string }>(), { height: 480, label: 'Map' })
const emit = defineEmits<{ pick: [dots: T[]] }>()
const { data: setup } = useQuery({ queryKey: ['map'], queryFn: () => get<{ streets: boolean; find: boolean; credit: string }>('/api/map'), staleTime: Infinity })

const box = ref<HTMLElement>()
const width = ref(800)
const middle = ref<Middle>({ lat: 0, lng: 0, zoom: 1 })
let watcher: ResizeObserver | undefined
const showAll = () => { middle.value = around(props.dots, width.value, props.height) }
onMounted(() => {
  watcher = new ResizeObserver(([e]) => { const first = width.value === 800; width.value = Math.max(200, e!.contentRect.width); if (first) showAll() })
  watcher.observe(box.value!)
  showAll()
})
onBeforeUnmount(() => watcher?.disconnect())
watch(() => props.dots, showAll)

const left = computed(() => across(middle.value.lng, middle.value.zoom) - width.value / 2)
const top = computed(() => down(middle.value.lat, middle.value.zoom) - props.height / 2)
const pins = computed(() => together(props.dots, middle.value.zoom).map((c) => ({ ...c, left: c.x - left.value, top: c.y - top.value })).filter((c) => c.left > -20 && c.top > -20 && c.left < width.value + 20 && c.top < props.height + 20))
const streets = computed(() => (setup.value?.streets ? tiles(middle.value, width.value, props.height) : []))
const ruler = computed(() => scale(middle.value, width.value))

function move(dx: number, dy: number) {
  const { zoom } = middle.value
  middle.value = { zoom, lng: lngAt(across(middle.value.lng, zoom) + dx, zoom), lat: Math.max(-85, Math.min(85, latAt(down(middle.value.lat, zoom) + dy, zoom))) }
}
/** @param x and y are the point that stays where it is */
function closer(by: number, x = width.value / 2, y = props.height / 2) {
  const zoom = Math.max(1, Math.min(CLOSEST, middle.value.zoom + by))
  if (zoom === middle.value.zoom) return
  const lng = lngAt(left.value + x, middle.value.zoom), lat = latAt(top.value + y, middle.value.zoom)
  middle.value = { zoom, lng: lngAt(across(lng, zoom) - x + width.value / 2, zoom), lat: latAt(down(lat, zoom) - y + props.height / 2, zoom) }
}
let held: { x: number; y: number } | null = null
function hold(e: PointerEvent) { if ((e.target as Element).closest('button')) return; held = { x: e.clientX, y: e.clientY }; (e.currentTarget as Element).setPointerCapture(e.pointerId) }
function drag(e: PointerEvent) { if (!held) return; move(held.x - e.clientX, held.y - e.clientY); held = { x: e.clientX, y: e.clientY } }
let turned = 0
function wheel(e: WheelEvent) {
  // Only with a key held, so the page can still be scrolled past the map.
  if (!e.ctrlKey && !e.metaKey) return
  e.preventDefault()
  if (e.timeStamp - turned < 120) return
  turned = e.timeStamp
  const at = box.value!.getBoundingClientRect()
  closer(e.deltaY < 0 ? 1 : -1, e.clientX - at.left, e.clientY - at.top)
}
const steps: Record<string, [number, number]> = { ArrowLeft: [-80, 0], ArrowRight: [80, 0], ArrowUp: [0, -80], ArrowDown: [0, 80] }
function key(e: KeyboardEvent) {
  if (steps[e.key]) { e.preventDefault(); move(...steps[e.key]!) } else if (e.key === '+' || e.key === '=') closer(1)
  else if (e.key === '-') closer(-1)
}
function pick(pin: { dots: T[]; left: number; top: number }) {
  const same = pin.dots.every((d) => d.lat === pin.dots[0]!.lat && d.lng === pin.dots[0]!.lng)
  if (pin.dots.length > 1 && !same && middle.value.zoom < CLOSEST) return closer(2, pin.left, pin.top)
  emit('pick', pin.dots)
}
</script>

<template>
  <div ref="box" class="relative touch-none overflow-hidden bg-raised select-none" :style="{ height: `${height}px` }" role="group" :aria-label="label" tabindex="0" @pointerdown="hold" @pointermove="drag" @pointerup="held = null" @pointercancel="held = null" @wheel="wheel" @keydown="key">
    <svg v-if="!setup?.streets" class="absolute inset-0 size-full opacity-60" aria-hidden="true"><defs><pattern id="place-grid" width="40" height="40" patternUnits="userSpaceOnUse"><path d="M40 0H0V40" fill="none" stroke="var(--ui-border)" /></pattern></defs><rect width="100%" height="100%" fill="url(#place-grid)" /></svg>
    <img v-for="t in streets" :key="t.key" :src="`/api/map/streets/${middle.zoom}/${t.x}/${t.y}`" alt="" draggable="false" class="absolute size-64 max-w-none" :style="{ left: `${t.left}px`, top: `${t.top}px` }">
    <button v-for="p in pins" :key="`${p.x} ${p.y}`" type="button" class="absolute flex min-h-6 min-w-6 -translate-1/2 items-center justify-center rounded-full border-2 border-white bg-(--ui-primary) px-1 text-xs font-semibold text-white shadow-md hover:z-10 focus-visible:z-10" :style="{ left: `${p.left}px`, top: `${p.top}px` }" :title="p.dots.length > 1 ? `${p.dots.length} here` : p.dots[0]!.title" :aria-label="p.dots.length > 1 ? `${p.dots.length} places close together` : p.dots[0]!.title" @click="pick(p)"><template v-if="p.dots.length > 1">{{ p.dots.length }}</template></button>
    <div class="absolute top-3 right-3 flex flex-col gap-1">
      <UButton color="neutral" variant="outline" icon="i-lucide-plus" aria-label="Closer" @click="closer(1)" /><UButton color="neutral" variant="outline" icon="i-lucide-minus" aria-label="Further away" @click="closer(-1)" /><UButton color="neutral" variant="outline" icon="i-lucide-scan" aria-label="Show all" @click="showAll" />
    </div>
    <div class="pointer-events-none absolute bottom-2 left-3 rounded bg-panel/85 px-2 py-1 text-xs"><span class="block border-b-2 border-(--ui-text-muted)" :style="{ width: `${ruler.width}px` }" />{{ formatNumber(ruler.km) }} km</div>
    <p v-if="setup?.streets" class="absolute right-0 bottom-0 bg-panel/85 px-2 py-0.5 text-xs"><a class="link" href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener noreferrer">{{ setup.credit }}</a></p>
  </div>
</template>

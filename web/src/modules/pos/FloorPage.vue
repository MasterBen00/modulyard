<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, put } from '../../core/api'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import { shapes, type Table } from './tables'

/** The room is drawn by moving tables to where they stand. */
interface Spot { id: string; name: string; area: string; shape: Table['shape']; seats: number | null; left: number | null; top: number | null }
const client = useQueryClient()
const { data } = useQuery({ queryKey: ['list', 'pos-floor'], queryFn: () => get<{ tables: Table[] }>('/api/pos/tables') })
const spots = ref<Spot[]>([])
const changed = ref(new Set<string>())
watch(data, (d) => { if (d && !changed.value.size) spots.value = d.tables.map((t) => ({ ...t, area: t.area ?? '', left: t.left === null ? null : Number(t.left), top: t.top === null ? null : Number(t.top) })) }, { immediate: true })
const areas = computed(() => [...new Set(spots.value.map((s) => s.area))])
const chosen = ref<string | null>(null)
const area = computed(() => (chosen.value !== null && areas.value.includes(chosen.value) ? chosen.value : areas.value[0] ?? ''))
const here = computed(() => spots.value.filter((s) => s.area === area.value))
const floor = ref<HTMLElement>()
const busy = ref(false)

const inside = (n: number) => Math.round(Math.min(100, Math.max(0, n)) * 10) / 10
function stand(s: Spot, left: number | null, top: number | null) {
  s.left = left === null ? null : inside(left)
  s.top = top === null ? null : inside(top)
  changed.value.add(s.id)
}
const moving = ref<string | null>(null)
function grab(s: Spot, e: PointerEvent) {
  if (e.button) return
  moving.value = s.id
  const box = floor.value!.getBoundingClientRect(), x = e.clientX, y = e.clientY, left = s.left!, top = s.top!
  const target = e.currentTarget as HTMLElement
  target.setPointerCapture(e.pointerId)
  // The middle of the table stands at the percent of what is left beside it, so it never sticks out.
  const wide = box.width - target.offsetWidth, high = box.height - target.offsetHeight
  const move = (m: PointerEvent) => stand(s, left + ((m.clientX - x) / wide) * 100, top + ((m.clientY - y) / high) * 100)
  const end = () => { moving.value = null; target.removeEventListener('pointermove', move); target.removeEventListener('pointerup', end); target.removeEventListener('pointercancel', end) }
  target.addEventListener('pointermove', move)
  target.addEventListener('pointerup', end)
  target.addEventListener('pointercancel', end)
}
const steps: Record<string, [number, number]> = { ArrowLeft: [-2, 0], ArrowRight: [2, 0], ArrowUp: [0, -2], ArrowDown: [0, 2] }
function key(s: Spot, e: KeyboardEvent) {
  const step = steps[e.key]
  if (step) { e.preventDefault(); stand(s, s.left! + step[0], s.top! + step[1]) }
  else if (e.key === 'Delete') stand(s, null, null)
}
/** The first free place, so that tables do not lie on top of each other. */
function add(s: Spot) {
  for (let top = 0; top <= 100; top += 25) for (let left = 0; left <= 100; left += 20)
    if (!here.value.some((o) => o.left !== null && Math.abs(o.left - left) < 18 && Math.abs(o.top! - top) < 20)) return stand(s, left, top)
  stand(s, 50, 50)
}
async function save() {
  busy.value = true
  if (await attempt(() => put('/api/pos/tables', spots.value.filter((s) => changed.value.has(s.id)).map((s) => ({ id: s.id, left: s.left, top: s.top }))), 'Drawing saved')) { changed.value = new Set(); await client.invalidateQueries({ queryKey: ['list', 'pos-floor'] }) }
  busy.value = false
}
</script>

<template>
  <PageHeader title="Floor plan" note="Move each table to where it stands. The till then shows the room like this."><UButton icon="i-lucide-check" :disabled="!changed.size" :loading="busy" @click="save">Save</UButton></PageHeader>
  <p v-if="data && !data.tables.length" class="panel p-8 text-center text-quiet">There are no tables yet. <RouterLink class="link" to="/r/pos.table/new">Add a table</RouterLink></p>
  <div v-else class="space-y-4">
    <div v-if="areas.length > 1" class="flex flex-wrap gap-2" role="group" aria-label="Rooms"><UButton v-for="a in areas" :key="a" size="sm" :color="a === area ? 'primary' : 'neutral'" :variant="a === area ? 'solid' : 'outline'" :aria-pressed="a === area" @click="chosen = a">{{ a || 'Without a room' }}</UButton></div>
    <div class="overflow-x-auto" tabindex="0" role="region" aria-label="Tables in the room">
      <div ref="floor" class="relative aspect-[16/10] w-full min-w-[34rem] rounded-xl border border-line bg-panel bg-[radial-gradient(var(--color-line)_1px,transparent_1px)] bg-[size:24px_24px]" role="group" :aria-label="`Drawing of ${area || 'the room'}`">
        <button v-for="s in here.filter((x) => x.left !== null)" :key="s.id" type="button" class="absolute flex -translate-x-(--x) -translate-y-(--y) cursor-grab touch-none flex-col items-center justify-center border border-brand/50 bg-brand/10 text-sm select-none" :class="[shapes[s.shape], moving === s.id && 'z-10 cursor-grabbing shadow-lg']" :style="{ left: `${s.left}%`, top: `${s.top}%`, '--x': `${s.left}%`, '--y': `${s.top}%` }" :aria-label="`${s.name}. Move it with the arrow keys, take it out with Delete`" @pointerdown="grab(s, $event)" @keydown="key(s, $event)">
          <span class="max-w-full truncate px-1 font-semibold">{{ s.name }}</span><span v-if="s.seats" class="text-xs text-quiet">{{ s.seats }} seats</span>
        </button>
        <p v-if="here.every((x) => x.left === null)" class="absolute inset-0 flex items-center justify-center p-6 text-center text-quiet">Add tables from the list below.</p>
      </div>
    </div>
    <section v-if="here.some((x) => x.left === null)" class="panel p-4 text-sm" aria-label="Not in the drawing">
      <h2 class="mb-3 font-semibold">Not in the drawing</h2>
      <div class="flex flex-wrap gap-2"><UButton v-for="s in here.filter((x) => x.left === null)" :key="s.id" color="neutral" variant="outline" icon="i-lucide-plus" @click="add(s)">{{ s.name }}</UButton></div>
    </section>
    <p class="text-sm text-quiet">Change the shape, seats and room of a table under <RouterLink class="link" to="/r/pos.table">Tables</RouterLink>. Press Delete on a table to take it out of the drawing.</p>
  </div>
</template>

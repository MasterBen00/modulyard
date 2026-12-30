<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, formatNumber, today } from '../../core/format'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** What the kitchen makes today, what has to go first, and the checks that keep food safe. */
interface Task { id: string; name: string; station: string | null; unit: string; need: string; have: string | null; make: string; made: string | null; useBy: string | null; minutes: number | null; how: string | null; person: string | null }
interface Point { id: string; name: string; kind: string; low: string | null; high: string | null; left: number; last: string | null; lastFine: boolean; whatToDo: string | null }
interface Board {
  date: string; tasks: Task[]; useNow: { name: string; station: string | null; made: string; unit: string; useBy: string }[]; points: Point[]; wasted: string
  events: { id: string; name: string; time: string; people: number; kind: string; place: string | null; allergies: string | null; dishes: { dish: string | null; text: string; course: string; makes: string; allergens: string[] }[] }[]
  avoid: { time: string; table: string | null; people: number; allergies: string }[]
}
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const date = computed(() => (/^\d{4}-\d{2}-\d{2}$/.test(String(route.query.date ?? '')) ? String(route.query.date) : today()))
const { data, error } = useQuery({ queryKey: computed(() => ['restaurant', 'kitchen', date.value]), queryFn: () => get<Board>(`/api/restaurant/kitchen?date=${date.value}`), refetchInterval: 60_000 })
const stations = computed(() => {
  const all = new Map<string, Task[]>()
  for (const t of data.value?.tasks ?? []) all.set(t.station ?? '', [...(all.get(t.station ?? '') ?? []), t])
  return [...all]
})
const finished = computed(() => data.value?.tasks.filter((t) => t.made !== null || Number(t.make) <= 0).length ?? 0)
const minutes = computed(() => data.value?.tasks.filter((t) => t.made === null && Number(t.make) > 0).reduce((sum, t) => sum + (t.minutes ?? 0), 0) ?? 0)
const go = (day: string) => router.replace({ query: day === today() ? {} : { date: day } })
const n = (x: string) => formatNumber(x, Number(x) % 1 ? 1 : 0)

const task = ref<Task | null>(null)
const point = ref<Point | null>(null)
const form = useForm()
const v = ref({ have: '', made: '', reading: '', fine: true, action: '' })
function clear() { form.problem.value = ''; form.fields.value = {} }
function openTask(t: Task) { clear(); v.value = { ...v.value, have: t.have === null ? '' : String(Number(t.have)), made: t.made === null ? '' : String(Number(t.made)) }; task.value = t }
function openPoint(p: Point) { clear(); v.value = { ...v.value, reading: '', fine: true, action: '' }; point.value = p }
const text = (s: string) => s.trim().replace(',', '.') || null
/** The number to make follows what is left from yesterday. */
const suggestion = computed(() => (task.value ? Math.max(Number(task.value.need) - (Number(text(v.value.have) ?? 0) || 0), 0) : 0))
const bad = computed(() => {
  if (!point.value) return false
  if (point.value.kind === 'YES_NO') return !v.value.fine
  const r = text(v.value.reading)
  return r !== null && ((point.value.low !== null && Number(r) < Number(point.value.low)) || (point.value.high !== null && Number(r) > Number(point.value.high)))
})
async function saveTask() {
  if (!(await form.submit(() => post(`/api/restaurant/kitchen/tasks/${task.value!.id}`, { have: text(v.value.have), made: text(v.value.made) })))) return
  task.value = null
  await client.invalidateQueries({ queryKey: ['restaurant', 'kitchen'] })
}
async function savePoint() {
  if (!(await form.submit(() => post('/api/restaurant/kitchen/checks', { point: point.value!.id, reading: point.value!.kind === 'TEMPERATURE' ? text(v.value.reading) : null, fine: v.value.fine, action: v.value.action.trim() || null })))) return
  point.value = null
  toast('Written down')
  await client.invalidateQueries({ queryKey: ['restaurant', 'kitchen'] })
}
const range = (p: Point) => (p.low !== null && p.high !== null ? `${n(p.low)} to ${n(p.high)} °C` : p.high !== null ? `at most ${n(p.high)} °C` : p.low !== null ? `at least ${n(p.low)} °C` : '')
</script>

<template>
  <PageHeader title="Kitchen list" :note="data ? `${finished} of ${data.tasks.length} ready${minutes ? `, about ${minutes} minutes of work left` : ''}` : undefined">
    <input :value="date" type="date" class="input w-auto" aria-label="Day" @change="go(($event.target as HTMLInputElement).value || today())">
    <UButton v-if="can('restaurant.waste.create')" to="/r/restaurant.waste/new" color="neutral" variant="outline" icon="i-lucide-trash-2">Waste</UButton>
  </PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <div v-else class="grid items-start gap-4 lg:grid-cols-[minmax(0,2fr)_minmax(0,1fr)]">
    <div class="space-y-4">
      <section v-if="data.avoid.length" class="panel border-l-4 border-l-warning p-4 text-sm" aria-label="Allergies today"><h2 class="font-semibold">Allergies on this day</h2><ul class="mt-2 space-y-1"><li v-for="(a, i) in data.avoid" :key="i"><b class="tabular-nums">{{ a.time }}</b>, table {{ a.table ?? 'not chosen' }}, {{ a.people }} people: <b>{{ a.allergies }}</b></li></ul></section>
      <section v-if="data.useNow.length" class="panel p-4 text-sm" aria-label="Use first"><h2 class="font-semibold">Use first</h2><ul class="mt-2 space-y-1"><li v-for="(u, i) in data.useNow" :key="i">{{ u.name }}, {{ n(u.made) }} {{ u.unit }} made, <span :class="u.useBy < date ? 'text-bad' : 'text-warning'">{{ u.useBy < date ? 'too old since' : 'use by' }} {{ formatDate(u.useBy) }}</span></li></ul></section>
      <section v-for="[name, tasks] in stations" :key="name" class="panel p-4 text-sm" :aria-label="name || 'To prepare'">
        <h2 class="font-semibold">{{ name || 'To prepare' }}</h2>
        <ul class="mt-2 divide-y divide-line">
          <li v-for="t in tasks" :key="t.id"><button type="button" class="flex w-full items-center gap-3 py-3 text-left hover:bg-quiet/5" :aria-label="`${t.name}: ${t.made !== null ? 'ready' : `make ${n(t.make)} ${t.unit}`}`" @click="openTask(t)">
            <UIcon :name="t.made !== null || Number(t.make) <= 0 ? 'i-lucide-circle-check' : 'i-lucide-circle'" class="size-5 shrink-0" :class="t.made !== null || Number(t.make) <= 0 ? 'text-success' : 'text-quiet'" />
            <span class="min-w-0 flex-1"><span class="font-medium">{{ t.name }}</span><span class="block text-xs text-quiet">{{ t.made !== null ? `Made ${n(t.made)} ${t.unit}${t.person ? ` by ${t.person}` : ''}${t.useBy ? `, use by ${formatDate(t.useBy)}` : ''}` : `Need ${n(t.need)}${t.have !== null ? `, have ${n(t.have)}` : ''}${t.minutes ? `, ${t.minutes} minutes` : ''}` }}</span></span>
            <span v-if="t.made === null" class="text-base font-semibold tabular-nums">{{ n(t.make) }} <span class="text-xs font-normal text-quiet">{{ t.unit }}</span></span>
          </button></li>
        </ul>
      </section>
      <p v-if="!data.tasks.length" class="panel p-4 text-sm text-quiet">Nothing to prepare. <RouterLink v-if="can('restaurant.prep_item.create')" to="/r/restaurant.prep_item" class="link">Say what the kitchen prepares each day</RouterLink></p>
      <section v-for="e in data.events" :key="e.id" class="panel p-4 text-sm" :aria-label="e.name">
        <h2 class="font-semibold"><RouterLink :to="`/r/restaurant.event/${e.id}`" class="link">{{ e.name }}</RouterLink></h2>
        <p class="text-quiet">{{ e.time }}, {{ e.people }} people{{ e.kind === 'AWAY' ? `, at ${e.place}` : '' }}</p><p v-if="e.allergies" class="font-medium text-warning">{{ e.allergies }}</p>
        <table v-if="e.dishes.length" class="mt-2 w-full"><tbody><tr v-for="(d, i) in e.dishes" :key="i" class="border-t border-line"><td class="py-1.5 pr-3">{{ d.text }}<span v-if="d.allergens.length" class="block text-xs text-quiet">{{ d.allergens.join(', ') }}</span></td><td class="py-1.5 text-right font-semibold tabular-nums">{{ n(d.makes) }}</td></tr></tbody></table>
      </section>
    </div>
    <section class="panel p-4 text-sm" aria-label="Food safety">
      <h2 class="font-semibold">Food safety</h2>
      <ul class="mt-2 divide-y divide-line"><li v-for="p in data.points" :key="p.id" class="flex items-center gap-3 py-2.5">
        <span class="min-w-0 flex-1"><span class="font-medium">{{ p.name }}</span><span class="block text-xs" :class="p.last && !p.lastFine ? 'text-bad' : 'text-quiet'">{{ [range(p), p.last ? `last ${p.last}` : ''].filter(Boolean).join(', ') }}</span></span>
        <UButton v-if="date === today()" size="sm" :color="p.left ? 'primary' : 'neutral'" :variant="p.left ? 'solid' : 'outline'" :icon="p.left ? undefined : 'i-lucide-check'" @click="openPoint(p)">{{ p.left ? (p.left > 1 ? `Check, ${p.left} left` : 'Check') : 'Again' }}</UButton>
      </li></ul>
      <p v-if="!data.points.length" class="mt-2 text-quiet">Nothing to check. <RouterLink v-if="can('restaurant.safety_point.create')" to="/r/restaurant.safety_point" class="link">Add fridges and other checks</RouterLink></p>
      <p v-if="Number(data.wasted) > 0" class="mt-3 border-t border-line pt-3">Thrown away on this day: <RouterLink to="/r/restaurant.waste" class="link">{{ formatMoney(data.wasted) }}</RouterLink></p>
    </section>
  </div>

  <ModalDialog v-if="task" :title="task.name" @close="task = null">
    <form class="space-y-4" novalidate @submit.prevent="saveTask">
      <p v-if="task.how" class="text-sm whitespace-pre-line text-quiet">{{ task.how }}</p>
      <div class="grid grid-cols-2 gap-4"><TextField v-model="v.have" :label="`Still there, ${task.unit}`" inputmode="decimal" :error="form.fields.value.have" /><TextField v-model="v.made" :label="`Made, ${task.unit}`" inputmode="decimal" :help="`Make ${n(String(suggestion))}`" :error="form.fields.value.made" /></div>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end gap-2"><UButton type="button" color="neutral" variant="outline" @click="v.made = String(suggestion)">Made it all</UButton><UButton type="submit" :loading="form.busy.value">Save</UButton></div>
    </form>
  </ModalDialog>
  <ModalDialog v-if="point" :title="point.name" @close="point = null">
    <form class="space-y-4" novalidate @submit.prevent="savePoint">
      <TextField v-if="point.kind === 'TEMPERATURE'" v-model="v.reading" label="Temperature, °C" required inputmode="decimal" :help="range(point) || undefined" :error="form.fields.value.reading" />
      <label v-else class="flex items-center gap-2 text-sm"><input v-model="v.fine" type="checkbox">Everything is fine</label>
      <template v-if="bad"><p v-if="point.whatToDo" class="rounded-md border border-warning bg-warning/10 p-3 text-sm whitespace-pre-line">{{ point.whatToDo }}</p><FormField v-slot="x" label="What did you do about it?" required :error="form.fields.value.action"><textarea :id="x.id" v-model="v.action" class="input min-h-20" maxlength="2000" /></FormField></template>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end gap-2"><UButton type="button" color="neutral" variant="outline" @click="point = null">Cancel</UButton><UButton type="submit" :loading="form.busy.value">Write it down</UButton></div>
    </form>
  </ModalDialog>
</template>

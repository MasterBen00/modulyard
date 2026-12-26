<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoment, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Point { at: string; value: string; lowest: string; highest: string }
const client = useQueryClient()
const days = ref(7)
const v = computed(() => props.record.values)
const { data } = useQuery({ queryKey: computed(() => ['assets', 'condition', props.record.id, days.value]), queryFn: () => get<Point[]>(`/api/m/assets/conditions/${props.record.id}/values?days=${days.value}`), refetchInterval: 60_000 })

// The drawing: time goes right, the value goes up, and the normal range is shaded.
const [W, H] = [600, 180]
const number = (x: unknown) => (x === null || x === undefined || x === '' ? null : Number(x))
const low = computed(() => number(v.value.low))
const high = computed(() => number(v.value.high))
const range = computed(() => {
  const all = [...(data.value ?? []).flatMap((p) => [Number(p.lowest), Number(p.highest)]), ...[low.value, high.value].filter((x): x is number => x !== null)]
  const [a, b] = [Math.min(...all), Math.max(...all)]
  const room = (b - a || 1) * 0.1
  return { from: a - room, to: b + room }
})
const y = (value: number) => H - ((value - range.value.from) / (range.value.to - range.value.from)) * H
const start = computed(() => (data.value?.length ? new Date(data.value[0]!.at).getTime() : 0))
const span = computed(() => (data.value?.length ? Math.max(1, new Date(data.value.at(-1)!.at).getTime() - start.value) : 1))
const x = (at: string) => ((new Date(at).getTime() - start.value) / span.value) * W
const line = computed(() => (data.value ?? []).map((p, i) => `${i ? 'L' : 'M'}${x(p.at).toFixed(1)} ${y(Number(p.value)).toFixed(1)}`).join(''))
const at = ref<Point | null>(null)
function point(e: PointerEvent) {
  const box = (e.currentTarget as SVGElement).getBoundingClientRect()
  const want = ((e.clientX - box.left) / box.width) * W
  at.value = (data.value ?? []).reduce<Point | null>((best, p) => (!best || Math.abs(x(p.at) - want) < Math.abs(x(best.at) - want) ? p : best), null)
}
const shown = computed(() => at.value ?? data.value?.at(-1) ?? null)

const value = ref('')
const form = useForm()
async function add() {
  if (!(await form.submit(() => post(`/api/m/assets/conditions/${props.record.id}/values`, { value: value.value })))) return
  value.value = ''
  toast('Value saved')
  await client.invalidateQueries()
}
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Values">
    <div class="flex flex-wrap items-center justify-between gap-2"><h2 class="font-semibold">Values</h2>
      <select v-model.number="days" class="input w-auto" aria-label="How far back"><option :value="1">1 day</option><option :value="7">1 week</option><option :value="30">1 month</option><option :value="365">1 year</option></select></div>
    <p v-if="data && !data.length" class="text-quiet">No values in this time.</p>
    <template v-else-if="data">
      <p v-if="shown" class="tabular-nums" aria-live="off"><span class="text-lg font-semibold">{{ formatNumber(shown.value) }} {{ v.unit }}</span> <span class="text-quiet">{{ formatMoment(shown.at) }}</span></p>
      <svg v-if="data.length > 1" :viewBox="`0 0 ${W} ${H}`" preserveAspectRatio="none" class="h-44 w-full touch-pan-y" role="img" :aria-label="`${v.name} over time. Lowest ${formatNumber(Math.min(...data.map((p) => Number(p.lowest))))}, highest ${formatNumber(Math.max(...data.map((p) => Number(p.highest))))} ${v.unit}.`" @pointermove="point" @pointerleave="at = null">
        <rect x="0" :width="W" :y="high === null ? 0 : y(high)" :height="(low === null ? H : y(low)) - (high === null ? 0 : y(high))" class="fill-brand/8" />
        <line v-if="high !== null" x1="0" :x2="W" :y1="y(high)" :y2="y(high)" class="stroke-quiet" stroke-dasharray="4 4" vector-effect="non-scaling-stroke" />
        <line v-if="low !== null" x1="0" :x2="W" :y1="y(low)" :y2="y(low)" class="stroke-quiet" stroke-dasharray="4 4" vector-effect="non-scaling-stroke" />
        <path :d="line" fill="none" class="stroke-brand" stroke-width="2" stroke-linejoin="round" vector-effect="non-scaling-stroke" />
        <line v-if="at" :x1="x(at.at)" :x2="x(at.at)" y1="0" :y2="H" class="stroke-line" vector-effect="non-scaling-stroke" />
      </svg>
      <p class="text-quiet">Normal is {{ low === null ? `up to ${formatNumber(high!)}` : high === null ? `from ${formatNumber(low)}` : `${formatNumber(low)} to ${formatNumber(high)}` }} {{ v.unit }}<template v-if="data.length > 1">, the shaded part</template>.</p>
      <details v-if="data.length"><summary class="cursor-pointer text-quiet">Show the last values as a list</summary>
        <ul class="mt-2 space-y-1 tabular-nums"><li v-for="p in data.slice(-20).reverse()" :key="p.at" class="flex justify-between gap-3"><span class="text-quiet">{{ formatMoment(p.at) }}</span><span>{{ formatNumber(p.value) }}</span></li></ul></details>
    </template>
    <form v-if="can('assets.reading.create') && !record.archived" class="flex items-end gap-2" @submit.prevent="add"><TextField v-model="value" class="min-w-0 flex-1" :label="`New value in ${v.unit}`" inputmode="decimal" :error="form.fields.value.value" /><UButton type="submit" :loading="form.busy.value" :disabled="!value">Save value</UButton></form>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
    <p class="text-xs text-quiet">A sensor sends its values to <code class="break-all">/api/m/assets/conditions/{{ record.id }}/values</code> with an API key.</p>
  </section>
</template>

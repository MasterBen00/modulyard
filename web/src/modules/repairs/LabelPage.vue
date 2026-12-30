<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'
import { formatMoment } from '../../core/format'
import type { One } from '../../core/records/types'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { qrPath } from '../../core/ui/qr'

/** A sticker for the thing on the shelf, and one for each thing that came with it. */
const route = useRoute()
const id = computed(() => route.params.job as string)
const { data, error } = useQuery({ queryKey: computed(() => ['repairs', 'label', id.value]), queryFn: async () => ({ job: (await get<One>(`/api/records/repairs.job/${id.value}`)).record, about: await get<{ device: string; contact: string; page: string | null }>(`/api/repairs/jobs/${id.value}`) }) })
const width = ref(localStorage.getItem('repair-label-width') ?? '62')
const height = ref(localStorage.getItem('repair-label-height') ?? '29')
watch([width, height], () => { localStorage.setItem('repair-label-width', width.value); localStorage.setItem('repair-label-height', height.value) })
const mm = (text: string, least: number, most: number) => Math.min(Math.max(Math.floor(Number(text)) || 0, least), most)
const w = computed(() => mm(width.value, 30, 200))
const h = computed(() => mm(height.value, 15, 200))
const all = ref(true)
const number = computed(() => String(data.value?.job.values.number ?? ''))
const code = computed(() => qrPath(`${location.origin}/repairs/scan/${encodeURIComponent(number.value)}`))
const labels = computed(() => { const d = data.value; if (!d) return []; const things = Array.isArray(d.job.values.things) ? d.job.values.things as string[] : []; return [d.about.device, ...(all.value ? things : [])] })
const box = computed(() => ({ width: `${w.value}mm`, height: `${h.value}mm` }))
const side = computed(() => { const s = `${Math.min(h.value - 4, w.value * 0.45)}mm`; return { width: s, height: s } })
const sheet = computed(() => `@page { size: ${w.value}mm ${h.value}mm; margin: 0; }`)
const print = () => window.print()
const promised = computed(() => data.value?.job.values.promisedAt as string | null | undefined)
</script>

<template>
  <PageHeader title="Label" :note="data ? `${number}, ${data.about.device}` : undefined" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-64 max-w-2xl rounded-xl" aria-label="Loading" />
  <div v-else class="max-w-2xl space-y-5 text-sm">
    <form class="panel space-y-4 p-5" @submit.prevent="print">
      <div class="grid grid-cols-2 gap-4"><TextField v-model="width" label="Width in mm" inputmode="numeric" /><TextField v-model="height" label="Height in mm" inputmode="numeric" /></div>
      <label v-if="Array.isArray(data.job.values.things) && data.job.values.things.length" class="flex items-center gap-2"><input v-model="all" type="checkbox">One more for each thing that came with it</label>
      <p class="text-quiet">Any phone that is signed in opens the repair with the QR picture. Print at 100%, without fitting to the page.</p>
      <div class="flex flex-wrap gap-2"><UButton type="submit" icon="i-lucide-printer">Print {{ labels.length > 1 ? `${labels.length} labels` : 'the label' }}</UButton><UButton color="neutral" variant="outline" :to="`/r/repairs.job/${id}`">Open the repair</UButton><UButton color="neutral" variant="outline" to="/repairs/new" icon="i-lucide-package-plus">Next customer</UButton></div>
    </form>
    <section aria-label="Preview"><h2 class="mb-2 font-medium">Preview</h2><div class="max-w-full overflow-x-auto"><div class="repair-label rounded-md border border-line" :style="box"><svg :viewBox="`0 0 ${code.size} ${code.size}`" :style="side" role="img" :aria-label="`QR picture of ${number}`"><path :d="code.path" /></svg><div><strong>{{ number }}</strong><p>{{ labels[0] }}</p><small>{{ data.about.contact }}</small><small v-if="promised">{{ formatMoment(promised) }}</small></div></div></div></section>
  </div>
  <Teleport to="body"><component :is="'style'">{{ sheet }}</component><div v-if="data" class="repair-labels" aria-hidden="true"><div v-for="(l, i) in labels" :key="i" class="repair-label" :style="box"><svg :viewBox="`0 0 ${code.size} ${code.size}`" :style="side"><path :d="code.path" /></svg><div><strong>{{ number }}</strong><p>{{ l }}</p><small>{{ data.about.contact }}</small><small v-if="promised">{{ formatMoment(promised) }}</small></div></div></div></Teleport>
</template>

<style>
.repair-label { display: flex; align-items: center; gap: 1.5mm; padding: 2mm; overflow: hidden; color: #000; background: #fff; font-size: 8pt; line-height: 1.25; }
.repair-label svg { flex: none; shape-rendering: crispEdges; }
.repair-label > div { min-width: 0; flex: 1; }
.repair-label strong { display: block; font-size: 11pt; overflow-wrap: anywhere; }
.repair-label p { display: -webkit-box; overflow: hidden; overflow-wrap: anywhere; -webkit-box-orient: vertical; -webkit-line-clamp: 2; }
.repair-label small { display: block; overflow: hidden; font-size: 7pt; text-overflow: ellipsis; white-space: nowrap; }
.repair-labels { display: none; }
@media print {
  body:has(> .repair-labels) > *:not(.repair-labels) { display: none !important; }
  .repair-labels { display: block; }
  .repair-labels .repair-label { break-inside: avoid; }
  .repair-labels .repair-label:not(:last-child) { break-after: page; }
}
</style>

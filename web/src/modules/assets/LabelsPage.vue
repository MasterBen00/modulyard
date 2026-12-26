<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import type { One, Rec } from '../../core/records/types'
import { company } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { qrPath } from '../../core/ui/qr'

const route = useRoute()
const kinds = { 'assets.asset': 'One asset', 'assets.place': 'All at a place', 'assets.category': 'A whole category' } as const
const kind = ref<keyof typeof kinds>('assets.asset')
const id = ref<string | null>((route.query.asset as string) || null)
const picked = ref('')
watch(kind, () => { id.value = null; picked.value = '' })
const { data, error } = useQuery({
  queryKey: computed(() => ['list', 'asset-labels', kind.value, id.value]), enabled: computed(() => !!id.value),
  queryFn: async (): Promise<Rec[]> => {
    if (kind.value === 'assets.asset') return [(await get<One>(`/api/records/assets.asset/${id.value}`)).record]
    const found: Rec[] = []
    for (let page = 0, total = 1; found.length < total && page < 10; page++) {
      const answer = await post<{ rows: Rec[]; total: number }>('/api/records/assets.asset/find', { filters: [{ field: kind.value === 'assets.place' ? 'placeId' : 'categoryId', operator: 'is', value: id.value }], sort: 'number', page, size: 100 })
      found.push(...answer.rows)
      total = answer.rows.length ? answer.total : 0
    }
    return found.filter((r) => r.values.state !== 'DISPOSED')
  },
})
watch(data, (rows) => { if (rows?.length && kind.value === 'assets.asset') picked.value ||= rows[0]!.values.name as string }, { immediate: true })

const paper = ref<'A4' | 'ROLL'>((localStorage.getItem('asset-label-paper') as 'ROLL' | null) ?? 'A4')
const width = ref(localStorage.getItem('asset-label-width') ?? '62')
const height = ref(localStorage.getItem('asset-label-height') ?? '29')
watch([paper, width, height], () => { localStorage.setItem('asset-label-paper', paper.value); localStorage.setItem('asset-label-width', width.value); localStorage.setItem('asset-label-height', height.value) })
const whole = (text: string, least: number, most: number) => Math.min(Math.max(Math.floor(Number(text)) || 0, least), most)
const copies = ref('1')
const skip = ref('0')
const mm = computed(() => (paper.value === 'A4' ? { w: 70, h: 37 } : { w: whole(width.value, 25, 200), h: whole(height.value, 15, 200) }))
const labels = computed(() => (data.value ?? []).flatMap((r) => {
  const number = String(r.values.number)
  const one = { id: r.id, name: String(r.values.name), number, ...qrPath(`${location.origin}/asset/find/${encodeURIComponent(number)}`) }
  return Array.from({ length: whole(copies.value, 1, 50) }, () => one)
}))
const gaps = computed(() => (paper.value === 'A4' ? whole(skip.value, 0, 23) : 0))
// A sheet has 8 rows of 37 mm, which leaves a millimetre of A4 over.
const sheet = computed(() => (paper.value === 'A4' ? '@page { size: A4 portrait; margin: 0; }' : `@page { size: ${mm.value.w}mm ${mm.value.h}mm; margin: 0; }`))
const box = computed(() => ({ width: `${mm.value.w}mm`, height: `${mm.value.h}mm` }))
const side = computed(() => { const s = `${Math.min(mm.value.h - 4, mm.value.w * 0.45)}mm`; return { width: s, height: s } })
const print = () => window.print()
</script>

<template>
  <PageHeader title="Print labels" note="The QR picture opens the asset on any phone, after signing in." />
  <form class="panel grid max-w-3xl items-start gap-4 p-5 sm:grid-cols-2" @submit.prevent="print">
    <FormField v-slot="x" label="Labels for"><select :id="x.id" v-model="kind" class="input"><option v-for="(title, key) in kinds" :key="key" :value="key">{{ title }}</option></select></FormField>
    <FormField v-slot="x" :label="kind === 'assets.asset' ? 'Asset' : kind === 'assets.place' ? 'Place' : 'Category'"><LinkInput :id="x.id" :key="kind" v-model="id" :link-to="kind" :label="picked" @picked="picked = $event?.label ?? ''" /></FormField>
    <FormField v-slot="x" label="Paper"><select :id="x.id" v-model="paper" class="input"><option value="A4">A4 sheet, 24 labels of 70 × 37 mm</option><option value="ROLL">Label roll</option></select></FormField>
    <TextField v-model="copies" label="Of each" inputmode="numeric" />
    <TextField v-if="paper === 'A4'" v-model="skip" label="Labels already used on the sheet" inputmode="numeric" />
    <template v-else><TextField v-model="width" label="Width in mm" inputmode="numeric" /><TextField v-model="height" label="Height in mm" inputmode="numeric" /></template>
    <p v-if="error" role="alert" class="text-sm text-bad sm:col-span-full">{{ error.message }}</p>
    <p v-else-if="data && !data.length" class="text-sm text-quiet sm:col-span-full">There are no assets here.</p>
    <p v-else class="text-sm text-quiet sm:col-span-full">Print at 100%, without fitting to the page.</p>
    <div class="sm:col-span-full"><UButton type="submit" icon="i-lucide-printer" :disabled="!labels.length">Print{{ labels.length > 1 ? ` ${labels.length} labels` : '' }}</UButton></div>
  </form>
  <section v-if="labels[0]" class="mt-6" aria-label="Preview">
    <h2 class="mb-2 text-sm font-medium">Preview</h2>
    <div class="max-w-full overflow-x-auto"><div class="asset-label rounded-md border border-line" :style="box"><svg :viewBox="`0 0 ${labels[0].size} ${labels[0].size}`" :style="side" role="img" :aria-label="`QR picture of ${labels[0].number}`"><path :d="labels[0].path" /></svg><div><strong>{{ labels[0].number }}</strong><p>{{ labels[0].name }}</p><small>{{ company?.name }}</small></div></div></div>
  </section>
  <Teleport to="body">
    <component :is="'style'">{{ sheet }}</component>
    <div v-if="labels.length" class="asset-labels" :class="paper === 'ROLL' && 'asset-roll'" aria-hidden="true">
      <div v-for="n in gaps" :key="`gap${n}`" class="asset-label" :style="box" />
      <div v-for="(l, i) in labels" :key="i" class="asset-label" :style="box"><svg :viewBox="`0 0 ${l.size} ${l.size}`" :style="side"><path :d="l.path" /></svg><div><strong>{{ l.number }}</strong><p>{{ l.name }}</p><small>{{ company?.name }}</small></div></div>
    </div>
  </Teleport>
</template>

<style>
.asset-label { display: flex; align-items: center; gap: 1.5mm; padding: 2mm; overflow: hidden; color: #000; background: #fff; font-size: 8pt; line-height: 1.25; }
.asset-label svg { flex: none; shape-rendering: crispEdges; }
.asset-label > div { min-width: 0; flex: 1; }
.asset-label strong { display: block; font-size: 10pt; overflow-wrap: anywhere; }
.asset-label p { display: -webkit-box; overflow: hidden; overflow-wrap: anywhere; -webkit-box-orient: vertical; -webkit-line-clamp: 3; }
.asset-label small { display: block; overflow: hidden; font-size: 7pt; text-overflow: ellipsis; white-space: nowrap; }
.asset-labels { display: none; }
@media print {
  body:has(> .asset-labels) > *:not(.asset-labels) { display: none !important; }
  .asset-labels { display: flex; flex-wrap: wrap; align-content: flex-start; width: 210mm; }
  .asset-labels.asset-roll { display: block; width: auto; }
  .asset-label { break-inside: avoid; }
  .asset-roll .asset-label:not(:last-child) { break-after: page; }
}
</style>

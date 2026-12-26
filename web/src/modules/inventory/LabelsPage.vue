<script setup lang="ts">
import JsBarcode from 'jsbarcode'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'
import { formatMoney } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import type { One } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useQuery } from '@tanstack/vue-query'

const route = useRoute()
const kind = ref<'catalogue.item' | 'inventory.location'>('catalogue.item')
const id = ref<string | null>((route.query.item as string) || null)
const picked = ref('')
const copies = ref('8')
const price = ref(true)
watch(kind, () => { id.value = null; picked.value = '' })
const { data, error } = useQuery({ queryKey: computed(() => ['record', kind.value, id.value]), enabled: computed(() => !!id.value), queryFn: () => get<One>(`/api/records/${kind.value}/${id.value}`) })
const values = computed(() => (id.value ? data.value?.record.values : undefined))
const code = computed(() => String(values.value?.barcode ?? (kind.value === 'catalogue.item' ? values.value?.code : null) ?? ''))
const amount = computed(() => Math.min(Math.max(Math.floor(Number(copies.value)) || 0, 0), 500))
watch(values, (v) => { if (v) picked.value ||= String(v.name) })
const vBars = (svg: SVGElement, { value }: { value: string }) => {
  const options = { width: 1.6, height: 44, margin: 0, fontSize: 13 }
  try {
    JsBarcode(svg, value, { ...options, format: /^\d{13}$/.test(value) ? 'EAN13' : 'CODE128' })
  } catch {
    // Thirteen digits with a wrong check digit are no EAN, but any scanner still reads them this way.
    try { JsBarcode(svg, value, { ...options, format: 'CODE128' }) } catch { svg.replaceChildren() }
  }
}
const print = () => window.print()
</script>

<template>
  <PageHeader title="Print labels" />
  <form class="panel grid max-w-3xl items-start gap-4 p-5 sm:grid-cols-2" @submit.prevent="print">
    <FormField v-slot="x" label="Label for"><select :id="x.id" v-model="kind" class="input"><option value="catalogue.item">An item</option><option value="inventory.location">A place</option></select></FormField>
    <FormField v-slot="x" :label="kind === 'catalogue.item' ? 'Item' : 'Place'"><LinkInput :id="x.id" :key="kind" v-model="id" :link-to="kind" :label="picked" @picked="picked = $event?.label ?? ''" /></FormField>
    <FormField v-slot="x" label="How many"><input :id="x.id" v-model="copies" class="input" inputmode="numeric" /></FormField>
    <label v-if="kind === 'catalogue.item'" class="flex items-center gap-2 text-sm sm:pt-8"><input v-model="price" type="checkbox" class="size-4 accent-brand" />Show the price</label>
    <p v-if="error" class="text-sm text-bad sm:col-span-full">{{ error.message }}</p>
    <p v-else-if="values && !code" class="text-sm text-bad sm:col-span-full">This has no barcode or code yet. Add one first.</p>
    <div class="sm:col-span-full"><UButton type="submit" icon="i-lucide-printer" :disabled="!values || !code || !amount">Print</UButton></div>
  </form>
  <Teleport to="body">
    <div v-if="values && code" class="labels" aria-label="Labels">
      <div v-for="n in amount" :key="n" class="label"><p>{{ values.name }}</p><svg v-bars="code" /><p v-if="price && kind === 'catalogue.item' && values.salesPrice"><strong>{{ formatMoney(values.salesPrice as string) }}</strong></p></div>
    </div>
  </Teleport>
  <section v-if="values && code" class="mt-6" aria-label="Preview">
    <h2 class="mb-2 text-sm font-medium">Preview</h2>
    <div class="inline-block rounded-lg border border-line bg-white p-3 text-center text-sm text-black"><p class="mb-1 max-w-56 truncate">{{ values.name }}</p><svg v-bars="code" class="mx-auto" /><p v-if="price && kind === 'catalogue.item' && values.salesPrice" class="mt-1 font-semibold">{{ formatMoney(values.salesPrice as string) }}</p></div>
  </section>
</template>

<style>
.labels { display: none; }
@media print {
  body:has(> .labels) > *:not(.labels) { display: none !important; }
  .labels { display: flex; flex-wrap: wrap; gap: 4mm; color: #000; background: #fff; }
  .label { width: 60mm; padding: 2mm; text-align: center; font-size: 9pt; break-inside: avoid; overflow: hidden; }
  .label svg { max-width: 100%; }
}
</style>

<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import JsBarcode from 'jsbarcode'
import { computed } from 'vue'
import { get } from '../../core/api'
import type { One } from '../../core/records/types'
import type { Lying } from './types'

const props = defineProps<{ record: One['record'] }>()
const query = useQuery({ queryKey: computed(() => ['bag-parcels', props.record.id, props.record.version]), queryFn: () => get<Lying[]>(`/api/delivery/bags/${props.record.id}/parcels`) })
const vBars = (el: SVGElement, b: { value: string }) => JsBarcode(el, b.value, { height: 60, fontSize: 18, margin: 0 })
const print = () => window.print()
</script>

<template>
  <section class="panel p-5 text-sm">
    <div class="flex items-center justify-between gap-3"><h2 class="font-semibold">Inside</h2><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-printer" @click="print">Print label</UButton></div>
    <p v-if="query.data.value && !query.data.value.length" class="mt-2 text-quiet">Nothing. Scan parcels at the hub to fill it.</p>
    <ul class="mt-2 divide-y divide-line"><li v-for="p in query.data.value" :key="p.code" class="flex justify-between gap-3 py-2"><RouterLink :to="`/r/delivery.job/${p.job}`" class="link tabular-nums">{{ p.code }}</RouterLink><span class="text-right text-quiet">{{ p.area }}{{ p.toward ? `, ${p.toward}` : '' }}</span></li></ul>
    <Teleport to="body"><div class="bag-label"><p class="far">{{ record.labels.toId }}</p><p>from {{ record.labels.fromId }}</p><svg v-bars="String(record.values.number)" /><p v-if="record.values.seal">Seal {{ record.values.seal }}</p></div></Teleport>
  </section>
</template>

<style>
.bag-label { display: none; }
@media print {
  body:has(> .bag-label) > *:not(.bag-label) { display: none !important; }
  .bag-label { display: block; color: #000; background: #fff; font-size: 14pt; text-align: center; }
  .bag-label .far { font-size: 40pt; font-weight: 700; }
}
</style>

<script setup lang="ts">
import { computed } from 'vue'
import { formatDate, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { qrPath } from '../../core/ui/qr'
import { usePrint } from './print'
import { copy, useSide } from './side'

/** The label for the boxes, with a code that shows buyers where it grew. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Label { company: string; number: string; crop: string; field: string; day: string; bestBefore: string | null; quantity: string; unit: string; page: string | null }
const { data: l } = useSide<Label>('farm.harvest', props.record.id, `/api/farm/harvests/${props.record.id}/label`)
const code = computed(() => qrPath(l.value?.page ?? `${location.origin}/r/farm.harvest/${props.record.id}`))
const { printing, print } = usePrint<boolean>()
</script>

<template>
  <section v-if="l" class="panel space-y-3 p-4 text-sm" aria-label="Label"><h2 class="font-semibold">Where it comes from</h2><p>{{ l.crop }}, {{ l.field }}</p><p v-if="l.page" class="flex flex-wrap gap-x-4 gap-y-1"><a :href="l.page" target="_blank" rel="noopener" class="link">Page for buyers</a><button type="button" class="link" @click="copy(l.page)">Copy the link</button></p><p v-else class="text-quiet">Open the page for buyers in the farm settings. Then the code on the label leads there.</p><UButton color="neutral" variant="outline" icon="i-lucide-printer" @click="print(true)">Print a label</UButton></section>
  <Teleport v-if="printing && l" to="body"><div class="farm-label" aria-hidden="true"><svg :viewBox="`-2 -2 ${code.size + 4} ${code.size + 4}`" shape-rendering="crispEdges"><path :d="code.path" fill="#000" /></svg><div><b>{{ l.crop }}</b><p>{{ l.company }}, {{ l.field }}</p><p>Harvested on {{ formatDate(l.day) }}</p><p v-if="l.bestBefore">Best before {{ formatDate(l.bestBefore) }}</p><p>{{ l.number }}, {{ formatNumber(l.quantity) }} {{ l.unit }}</p></div></div></Teleport>
</template>

<style>
.farm-label { display: none; }
@media print {
  body:has(> .farm-label) > *:not(.farm-label) { display: none !important; }
  .farm-label { display: flex; gap: 4mm; width: 95mm; padding: 3mm; border: 0.3mm solid #000; color: #000; background: #fff; font-size: 9pt; line-height: 1.35; }
  .farm-label svg { width: 34mm; height: 34mm; flex: none; }
  .farm-label b { font-size: 14pt; line-height: 1.15; }
}
</style>

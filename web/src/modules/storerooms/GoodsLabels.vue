<script setup lang="ts">
import { computed } from 'vue'
import type { Rec } from '../../core/records/types'
import { qrPath } from '../../core/ui/qr'

/** One label for each box, with a picture that opens the batch on any phone that is signed in. */
const props = defineProps<{ record: Rec }>()
const code = qrPath(`${location.origin}/r/storerooms.goods/${props.record.id}`)
const boxes = computed(() => Math.min(200, Math.max(1, Number(props.record.values.remaining) || 1)))
</script>

<template>
  <Teleport to="body"><div class="goods-labels" aria-hidden="true"><article v-for="n in boxes" :key="n"><svg :viewBox="`-2 -2 ${code.size + 4} ${code.size + 4}`" shape-rendering="crispEdges"><path :d="code.path" fill="#000" /></svg><div><b>{{ record.values.place }}</b><p>{{ record.values.name }}, box {{ n }} of {{ boxes }}</p><p>{{ record.labels.contractId }}</p><p class="what">{{ record.values.description }}</p></div></article></div></Teleport>
</template>

<style>
.goods-labels { display: none; }
@media print {
  @page { size: auto; margin: 8mm; }
  body:has(> .goods-labels) > *:not(.goods-labels) { display: none !important; }
  .goods-labels { display: block; color: #000; background: #fff; }
  .goods-labels article { display: flex; gap: 4mm; width: 90mm; height: 40mm; padding: 3mm; margin-bottom: 4mm; border: 0.3mm solid #000; break-inside: avoid; overflow: hidden; font-size: 9pt; line-height: 1.3; }
  .goods-labels svg { width: 32mm; height: 32mm; flex: none; }
  .goods-labels b { font-size: 16pt; line-height: 1.1; }
  .goods-labels .what { max-height: 10mm; overflow: hidden; }
}
</style>

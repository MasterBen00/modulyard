<script setup lang="ts">
import { computed } from 'vue'
import type { Rec } from '../../core/records/types'
import { qrPath } from '../../core/ui/qr'
import { SEASONS } from './kit'

/** One label for each wheel, with a picture that opens the set on any phone that is signed in. */
const props = defineProps<{ record: Rec }>()
const code = qrPath(`${location.origin}/r/garage.tyres/${props.record.id}`)
const wheels = computed(() => { const n = Math.min(8, Math.max(1, Number(props.record.values.pieces) || 4)); return Array.from({ length: n }, (_, i) => (n === 4 ? ['Front left', 'Front right', 'Rear left', 'Rear right'][i]! : `${i + 1} of ${n}`)) })
</script>

<template>
  <Teleport to="body"><div class="tyre-labels" aria-hidden="true"><article v-for="w in wheels" :key="w"><svg :viewBox="`-2 -2 ${code.size + 4} ${code.size + 4}`" shape-rendering="crispEdges"><path :d="code.path" fill="#000" /></svg><div><b>{{ record.values.place || record.values.number }}</b><p class="wheel">{{ w }}</p><p>{{ record.labels.deviceId }}</p><p>{{ SEASONS[String(record.values.season)] }}, {{ record.values.number }}</p><p>{{ record.values.size }}</p></div></article></div></Teleport>
</template>

<style>
.tyre-labels { display: none; }
@media print {
  @page { size: auto; margin: 8mm; }
  body:has(> .tyre-labels) > *:not(.tyre-labels) { display: none !important; }
  .tyre-labels { display: block; color: #000; background: #fff; }
  .tyre-labels article { display: flex; gap: 4mm; width: 90mm; height: 42mm; padding: 3mm; margin-bottom: 4mm; border: 0.3mm solid #000; break-inside: avoid; overflow: hidden; font-size: 9pt; line-height: 1.3; }
  .tyre-labels svg { width: 34mm; height: 34mm; flex: none; }
  .tyre-labels b { font-size: 17pt; line-height: 1.1; }
  .tyre-labels .wheel { font-size: 11pt; font-weight: 700; }
}
</style>

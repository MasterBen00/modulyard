<script setup lang="ts">
/** A receipt or a statement on one sheet of paper. */
defineProps<{ company: string; details: string | null; title: string; under: string; to: string; lines: [string, string][]; total?: string }>()
</script>

<template>
  <Teleport to="body"><article class="charity-print" aria-hidden="true"><header><div><b>{{ company }}</b><p>{{ details }}</p></div><div><h1>{{ title }}</h1><p>{{ under }}</p></div></header><p class="to">{{ to }}</p><table><tbody><tr v-for="([name, value], i) in lines" :key="i"><td>{{ name }}</td><td>{{ value }}</td></tr></tbody><tfoot v-if="total"><tr><td>Together</td><td>{{ total }}</td></tr></tfoot></table><slot /></article></Teleport>
</template>

<style>
.charity-print { display: none; }
@media print {
  @page { size: A4; margin: 18mm; }
  body:has(> .charity-print) > *:not(.charity-print) { display: none !important; }
  .charity-print { display: block; background: #fff; color: #000; font-size: 11pt; line-height: 1.45; }
  .charity-print header { display: flex; justify-content: space-between; gap: 10mm; padding-bottom: 6mm; border-bottom: 0.4mm solid #000; }
  .charity-print header div:last-child { text-align: right; }
  .charity-print h1 { font-size: 18pt; font-weight: 700; line-height: 1.2; }
  .charity-print header p, .charity-print .to { white-space: pre-line; }
  .charity-print .to { margin: 10mm 0; }
  .charity-print table { width: 100%; border-collapse: collapse; margin-bottom: 8mm; }
  .charity-print tr { break-inside: avoid; }
  .charity-print td { padding: 2mm 0; border-bottom: 0.2mm solid #bbb; vertical-align: top; }
  .charity-print td:last-child { padding-left: 6mm; text-align: right; font-variant-numeric: tabular-nums; }
  .charity-print tfoot td { font-weight: 700; border-top: 0.4mm solid #000; border-bottom: 0; }
}
</style>

<script setup lang="ts">
/** One sheet of paper of the workshop. */
defineProps<{ company: string; details?: string | null; title: string; under: string }>()
</script>

<template>
  <Teleport to="body"><article class="garage-print" aria-hidden="true"><header><div><b>{{ company }}</b><p>{{ details }}</p></div><div><h1>{{ title }}</h1><p>{{ under }}</p></div></header><slot /></article></Teleport>
</template>

<style>
.garage-print { display: none; }
@media print {
  @page { size: A4; margin: 16mm; }
  body:has(> .garage-print) > *:not(.garage-print) { display: none !important; }
  .garage-print { display: block; background: #fff; color: #000; font-size: 10.5pt; line-height: 1.4; }
  .garage-print header { display: flex; justify-content: space-between; gap: 10mm; padding-bottom: 5mm; margin-bottom: 6mm; border-bottom: 0.4mm solid #000; }
  .garage-print header div:last-child { text-align: right; }
  .garage-print h1 { font-size: 17pt; font-weight: 700; line-height: 1.2; }
  .garage-print h2 { margin: 5mm 0 1mm; font-size: 12pt; font-weight: 700; break-after: avoid; }
  .garage-print header p, .garage-print .text { white-space: pre-line; }
  .garage-print table { width: 100%; border-collapse: collapse; }
  .garage-print tr { break-inside: avoid; }
  .garage-print td { padding: 1.5mm 0; border-bottom: 0.2mm solid #bbb; vertical-align: top; }
  .garage-print td + td { padding-left: 5mm; }
  .garage-print td:last-child { text-align: right; }
  .garage-print .sign { margin-top: 10mm; break-inside: avoid; }
  .garage-print .sign img { height: 22mm; }
}
</style>

<script setup lang="ts">
import { formatDate, formatNumber } from '../../core/format'
import type { FillView } from './kit'

/** One label for each medicine, only on paper. */
defineProps<{ fill: FillView }>()
</script>

<template>
  <Teleport to="body"><div class="medicine-labels" aria-hidden="true"><component :is="'style'">@page { size: 80mm 50mm; margin: 0; }</component>
    <article v-for="l in fill.lines" :key="l.id" class="medicine-label"><p class="who">{{ fill.patient }}</p><p class="what">{{ l.name }}<template v-if="l.strength && !l.name.toLowerCase().includes(l.strength.toLowerCase())">, {{ l.strength }}</template>, {{ formatNumber(l.quantity) }}</p><p class="dose">{{ l.dose }}</p><p v-if="l.warnings">{{ l.warnings }}</p><p v-if="l.cold">Keep it in the fridge.</p><p v-if="fill.labelNote">{{ fill.labelNote }}</p>
      <p class="small">{{ [fill.pharmacy, fill.number, formatDate(fill.date), fill.doctor, l.lots.length ? `batch ${l.lots.join(', ')}` : ''].filter(Boolean).join(', ') }}</p></article></div></Teleport>
</template>

<style>
.medicine-labels { display: none; }
@media print {
  body:has(> .medicine-labels) > *:not(.medicine-labels) { display: none !important; }
  .medicine-labels { display: block; background: #fff; color: #000; font-size: 8pt; line-height: 1.25; }
  .medicine-label { box-sizing: border-box; width: 80mm; height: 50mm; padding: 3mm; overflow: hidden; break-after: page; }
  .medicine-label .who { font-size: 9pt; }
  .medicine-label .what { font-weight: 600; }
  .medicine-label .dose { margin: 1mm 0; font-size: 12pt; font-weight: 700; }
  .medicine-label .small { margin-top: 1mm; font-size: 6.5pt; }
}
</style>

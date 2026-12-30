<script setup lang="ts">
defineProps<{ company: string; number: string; name: string; text: string; signed?: string | null; signature?: string | null }>()
</script>
<template>
  <Teleport to="body"><article class="law-letter-print" aria-hidden="true">
    <p>{{ company }} · {{ number }}</p><h1>{{ name }}</h1>
    <div class="law-letter-body">{{ text }}</div>
    <p v-if="signed">Signed by {{ signed }}<template v-if="signature"> · {{ signature }}</template></p>
  </article></Teleport>
</template>
<style>
.law-letter-print { display: none; }
@media print {
  @page { margin: 20mm; }
  body:has(> .law-letter-print) > *:not(.law-letter-print) { display: none !important; }
  .law-letter-print { display: block; color: #000; background: #fff; font: 11pt/1.6 Georgia, serif; overflow-wrap: anywhere; }
  .law-letter-print h1 { margin: 0 0 1em; font-size: 20pt; }
  .law-letter-body { white-space: pre-wrap; margin-bottom: 1rem; }
}
</style>

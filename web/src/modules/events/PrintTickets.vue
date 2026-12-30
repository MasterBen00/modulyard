<script setup lang="ts">
import { computed } from 'vue'
import { qrPath } from '../../core/ui/qr'
import { what } from './kit'

/** Tickets or badges, only on paper. A badge folds into a holder and shows the name in large letters. */
const props = defineProps<{ kind: 'tickets' | 'badges'; company: string; event: string; when: string; place: string | null; rules: string | null; base: string; tickets: { id: string; code: string; name: string; kind: string; area: string | null; seat: string | null }[] }>()
const all = computed(() => props.tickets.map((t) => ({ ...t, what: what(t), qr: qrPath(`${props.base}/${t.code}`) })))
</script>

<template>
  <Teleport to="body"><div class="event-print" aria-hidden="true"><component :is="'style'">{{ kind === 'badges' ? '@page { size: 90mm 55mm; margin: 0; }' : '@page { size: A4; margin: 14mm; }' }}</component>
    <template v-if="kind === 'badges'"><article v-for="t in all" :key="t.id" class="event-badge"><div><p class="small">{{ event }}</p><p class="name">{{ t.name }}</p><p>{{ t.kind }}</p></div><svg :viewBox="`0 0 ${t.qr.size} ${t.qr.size}`"><path :d="t.qr.path" fill="#000" /></svg></article></template>
    <template v-else><article v-for="t in all" :key="t.id" class="event-ticket"><div><p class="small">{{ company }}</p><h1>{{ event }}</h1><p>{{ when }}</p><p v-if="place">{{ place }}</p><p class="name">{{ t.what }}</p><p>{{ t.name }}</p><p v-if="rules" class="small rules">{{ rules }}</p></div><div class="code"><svg :viewBox="`0 0 ${t.qr.size} ${t.qr.size}`"><path :d="t.qr.path" fill="#000" /></svg><p>{{ t.code }}</p></div></article></template></div></Teleport>
</template>

<style>
.event-print { display: none; }
@media print {
  body:has(> .event-print) > *:not(.event-print) { display: none !important; }
  .event-print { display: block; background: #fff; color: #000; font-size: 10pt; line-height: 1.4; }
  .event-print .small { font-size: 8pt; }
  .event-ticket { display: flex; justify-content: space-between; gap: 8mm; padding: 6mm; margin-bottom: 8mm; border: 0.3mm solid #000; border-radius: 2mm; break-inside: avoid; }
  .event-ticket h1 { font-size: 15pt; font-weight: 700; line-height: 1.2; }
  .event-ticket .name { margin-top: 3mm; font-size: 12pt; font-weight: 700; }
  .event-ticket .rules { margin-top: 3mm; white-space: pre-line; }
  .event-ticket .code { flex: none; width: 38mm; text-align: center; font-size: 9pt; }
  .event-badge { box-sizing: border-box; display: flex; align-items: center; justify-content: space-between; gap: 4mm; width: 90mm; height: 55mm; padding: 6mm; overflow: hidden; break-after: page; }
  .event-badge .name { font-size: 20pt; font-weight: 700; line-height: 1.1; overflow-wrap: anywhere; }
  .event-badge svg { flex: none; width: 22mm; }
}
</style>

<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'
import { formatNumber } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import { qrPath } from '../../core/ui/qr'

/** One ticket for each bundle, 21 on an A4 sheet to cut apart. */
interface One { id: string; code: string; product: string; unit: string; quantity: string; steps: { work: string; name: string }[] }
const route = useRoute()
const { data, error } = useQuery({ queryKey: ['list', 'bundles', route.params.id], queryFn: () => get<One[]>(`/api/manufacturing/orders/${route.params.id}/bundles`) })
const tickets = computed(() => (data.value ?? []).map((b) => ({ ...b, ...qrPath(`${location.origin}/manufacturing/bundle/${encodeURIComponent(b.code)}`) })))
const print = () => window.print()
</script>

<template>
  <PageHeader title="Bundle tickets" note="Tie one to each bundle. The QR picture opens it on any phone, after signing in."><UButton icon="i-lucide-printer" :disabled="!tickets.length" @click="print">Print {{ tickets.length }}</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <div class="flex max-w-full flex-wrap gap-3 overflow-x-auto"><div v-for="t in tickets.slice(0, 12)" :key="t.id" class="bundle-ticket rounded-md border border-line"><svg :viewBox="`0 0 ${t.size} ${t.size}`" role="img" :aria-label="`QR picture of ${t.code}`"><path :d="t.path" /></svg><div><strong>{{ t.code }}</strong><b>{{ formatNumber(t.quantity) }} {{ t.unit }}</b><p>{{ t.product }}</p><small>{{ t.steps.map((s) => s.name).join(' · ') }}</small></div></div></div>
  <p v-if="tickets.length > 12" class="mt-3 text-sm text-quiet">And {{ tickets.length - 12 }} more.</p>
  <Teleport to="body">
    <component :is="'style'">@page { size: A4 portrait; margin: 0; }</component>
    <div v-if="tickets.length" class="bundle-tickets" aria-hidden="true"><div v-for="t in tickets" :key="t.id" class="bundle-ticket"><svg :viewBox="`0 0 ${t.size} ${t.size}`"><path :d="t.path" /></svg><div><strong>{{ t.code }}</strong><b>{{ formatNumber(t.quantity) }} {{ t.unit }}</b><p>{{ t.product }}</p><small>{{ t.steps.map((s) => s.name).join(' · ') }}</small></div></div></div>
  </Teleport>
</template>

<style>
.bundle-ticket { display: flex; align-items: center; gap: 2mm; width: 70mm; height: 42mm; padding: 3mm; overflow: hidden; color: #000; background: #fff; font-size: 8pt; line-height: 1.25; }
.bundle-ticket svg { flex: none; width: 28mm; height: 28mm; shape-rendering: crispEdges; }
.bundle-ticket > div { min-width: 0; flex: 1; }
.bundle-ticket strong, .bundle-ticket b { display: block; font-size: 9pt; overflow-wrap: anywhere; }
.bundle-ticket b { font-size: 12pt; }
.bundle-ticket p, .bundle-ticket small { display: -webkit-box; overflow: hidden; overflow-wrap: anywhere; -webkit-box-orient: vertical; -webkit-line-clamp: 3; }
.bundle-ticket small { font-size: 6.5pt; }
.bundle-tickets { display: none; }
@media print {
  body:has(> .bundle-tickets) > *:not(.bundle-tickets) { display: none !important; }
  .bundle-tickets { display: flex; flex-wrap: wrap; align-content: flex-start; width: 210mm; }
  .bundle-tickets .bundle-ticket { break-inside: avoid; outline: 0.1mm dashed #999; }
}
</style>

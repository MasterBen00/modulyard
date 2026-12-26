<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'
import PageHeader from '../../core/ui/PageHeader.vue'
import ParcelLabel, { type Label } from './ParcelLabel.vue'

/** A label for each parcel of one job, or for all that a merchant sent in on one day. */
const route = useRoute()
const asked = computed(() => new URLSearchParams(Object.entries(route.query).filter(([k, v]) => ['job', 'merchant', 'day'].includes(k) && typeof v === 'string') as [string, string][]).toString())
const { data, error } = useQuery({ queryKey: computed(() => ['parcel-labels', asked.value]), queryFn: () => get<Label[]>(`/api/delivery/labels?${asked.value}`) })
const back = computed(() => (route.query.job ? { to: `/r/delivery.job/${route.query.job}`, title: 'Delivery job' } : { to: `/r/delivery.merchant/${route.query.merchant}`, title: 'Merchant' }))
const print = () => window.print()
</script>

<template>
  <PageHeader title="Parcel labels" note="Stick one on each parcel. The barcode is scanned at the hub and at the door." :back><UButton icon="i-lucide-printer" :disabled="!data?.length" @click="print">Print</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <p v-else-if="data && !data.length" class="text-sm text-quiet">No parcels were sent in on this day.</p>
  <div class="flex flex-wrap gap-4" role="group" aria-label="Labels"><ParcelLabel v-for="l in data" :key="l.code" class="rounded-lg border border-line p-4" :label="l" /></div>
  <Teleport to="body"><div class="parcel-labels" aria-hidden="true"><ParcelLabel v-for="l in data" :key="l.code" :label="l" /></div></Teleport>
</template>

<style>
.parcel-label { width: 100mm; max-width: 100%; background: #fff; color: #000; }
.parcel-labels { display: none; }
@media print {
  body:has(> .parcel-labels) > *:not(.parcel-labels) { display: none !important; }
  .parcel-labels { display: flex; flex-wrap: wrap; gap: 5mm; }
  .parcel-labels .parcel-label { padding: 4mm; outline: 0.2mm solid #000; break-inside: avoid; }
}
</style>

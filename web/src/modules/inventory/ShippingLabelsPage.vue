<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'
import PageHeader from '../../core/ui/PageHeader.vue'
import { tree, type Packed } from './packages'
import ShippingLabel from './ShippingLabel.vue'

/** One label for each package: where it goes, which one of how many, its weight and a barcode of its number. */
const id = String(useRoute().params.id)
const { data, error } = useQuery({ queryKey: ['list', 'packages', id], queryFn: () => get<Packed>(`/api/inventory/deliveries/${id}/packages`) })
const inner = ref(false)
const contents = ref(false)
const rows = computed(() => tree(data.value?.packages ?? []).filter((r) => inner.value || !r.level))
const nested = computed(() => data.value?.packages.some((p) => p.insideId))
const print = () => window.print()
</script>

<template>
  <PageHeader title="Shipping labels" :note="data ? (data.number === 'Draft' ? `For ${data.contact}` : `${data.number}, for ${data.contact}`) : undefined" :back="{ to: `/r/inventory.delivery/${id}`, title: 'Delivery' }">
    <UButton icon="i-lucide-printer" :disabled="!rows.length" @click="print">Print</UButton>
  </PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <template v-else-if="data">
    <p v-if="!data.to" class="panel mb-4 max-w-3xl px-4 py-3 text-sm">This delivery has no address yet. The label shows only the name.</p>
    <div class="mb-6 flex flex-wrap gap-6 text-sm">
      <label v-if="nested" class="flex items-center gap-2"><input v-model="inner" type="checkbox" class="size-4 accent-brand" />Also for packages inside others</label>
      <label class="flex items-center gap-2"><input v-model="contents" type="checkbox" class="size-4 accent-brand" />Say what is in it</label>
    </div>
    <div class="flex flex-wrap gap-4" aria-label="Labels" role="group">
      <ShippingLabel v-for="(r, i) in rows" :key="r.pack.id" class="rounded-lg border border-line p-4" :delivery="data" :pack="r.pack" :kind="r.kind" :at="i + 1" :of="rows.length" :contents />
    </div>
    <Teleport to="body"><div class="shipping" aria-hidden="true"><ShippingLabel v-for="(r, i) in rows" :key="r.pack.id" :delivery="data" :pack="r.pack" :kind="r.kind" :at="i + 1" :of="rows.length" :contents /></div></Teleport>
    <p v-if="!rows.length" class="text-sm text-quiet">Nothing is packed yet.</p>
  </template>
</template>

<style>
.ship { width: 100mm; max-width: 100%; }
.shipping { display: none; }
@media print {
  body:has(> .shipping) > *:not(.shipping) { display: none !important; }
  .shipping { display: flex; flex-wrap: wrap; gap: 5mm; }
  .shipping .ship { padding: 4mm; outline: 0.2mm solid #000; break-inside: avoid; }
}
</style>

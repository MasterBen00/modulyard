<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import type { Rec } from '../../core/records/types'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { suggest, type Waiting } from './rounds'

/** Several deliveries fetched in one walk, each into its own basket. */
interface Round { id: string; number: string; warehouse: string; zone: string | null; madeBy: string | null; steps: number; done: number }
const router = useRouter()
const { data: warehouses } = useQuery({ queryKey: ['list', 'inventory.warehouse', 'rounds'], queryFn: () => post<{ rows: Rec[] }>('/api/records/inventory.warehouse/find', { size: 100 }).then((r) => r.rows) })
const warehouse = ref('')
watch(warehouses, (all) => { if (all?.length && !warehouse.value) warehouse.value = all[0]!.id }, { immediate: true })
const zone = ref<string | null>(null)
watch(warehouse, () => (zone.value = null))
const { data, error } = useQuery({
  queryKey: computed(() => ['inventory', 'rounds', warehouse.value, zone.value]), enabled: computed(() => !!warehouse.value),
  queryFn: () => get<{ open: Round[]; waiting: Waiting[] }>(`/api/inventory/rounds?warehouse=${warehouse.value}${zone.value ? `&zone=${zone.value}` : ''}`),
})
const chosen = ref<string[]>([])
watch(data, (d) => (chosen.value = chosen.value.filter((id) => d?.waiting.some((w) => w.id === id))))
const most = ref(8)
const form = useForm()
const start = () => form.submit(async () => { await router.push(`/inventory/rounds/${(await post<{ id: string }>('/api/inventory/rounds', { warehouse: warehouse.value, zone: zone.value, deliveries: chosen.value })).id}`) })
</script>

<template>
  <PageHeader title="Picking rounds" note="Fetch the goods of several deliveries in one walk. Each delivery gets a basket with its own number." />
  <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-64 w-full rounded-xl" aria-label="Loading" />
  <div v-else class="max-w-3xl space-y-6">
    <section v-if="data.open.length" class="panel p-4" aria-label="Going on now">
      <h2 class="font-semibold">Going on now</h2>
      <ul class="mt-2 divide-y divide-line"><li v-for="r in data.open" :key="r.id"><RouterLink :to="`/inventory/rounds/${r.id}`" class="flex min-h-11 items-center justify-between gap-3 py-2 text-sm hover:text-brand"><span class="min-w-0"><span class="block font-medium">{{ r.number }}</span><span class="block break-words text-quiet">{{ [r.zone ?? r.warehouse, r.madeBy].filter(Boolean).join(', ') }}</span></span><span class="shrink-0 tabular-nums">{{ r.done }} of {{ r.steps }}</span></RouterLink></li></ul>
    </section>
    <section class="panel space-y-4 p-4" aria-label="New round">
      <h2 class="font-semibold">New round</h2>
      <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
        <label class="block text-sm"><span class="mb-1.5 block font-medium">Warehouse</span><select v-model="warehouse" class="input" aria-label="Warehouse"><option v-for="w in warehouses" :key="w.id" :value="w.id">{{ w.values.name }}</option></select></label>
        <div class="text-sm"><p class="mb-1.5 font-medium">Only this zone</p><LinkInput v-model="zone" link-to="inventory.location" :where="`warehouseId=${warehouse}`" label="Only this zone" /></div>
      </div>
      <p v-if="!data.waiting.length" class="text-sm text-quiet">Nothing waits to be fetched here. Goods show up once they are reserved for a delivery.</p>
      <template v-else>
        <div class="flex flex-wrap items-center gap-2 text-sm">
          <UButton color="neutral" variant="outline" size="sm" icon="i-lucide-route" @click="chosen = suggest(data.waiting, most)">Suggest a round</UButton>
          <label class="flex items-center gap-2">of up to <input v-model.number="most" class="input w-16 text-right" type="number" min="1" max="30" aria-label="Most deliveries" /> deliveries</label>
        </div>
        <ul class="divide-y divide-line">
          <li v-for="w in data.waiting" :key="w.id"><label class="flex min-h-11 items-center gap-3 py-2 text-sm"><input v-model="chosen" type="checkbox" class="size-4 shrink-0" :value="w.id" /><span class="min-w-0 flex-1"><span class="block font-medium break-words">{{ [w.contact, w.order].filter(Boolean).join(', ') }}</span><span class="block text-quiet">{{ w.date ? formatDate(w.date) : '' }}<span v-if="w.urgent" class="font-medium text-bad"> Urgent</span></span></span><span class="shrink-0 text-quiet">{{ w.places.length === 1 ? '1 place' : `${w.places.length} places` }}</span></label></li>
        </ul>
        <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton :disabled="!chosen.length || chosen.length > 30" :loading="form.busy.value" @click="start">{{ chosen.length ? `Start with ${chosen.length === 1 ? '1 delivery' : `${chosen.length} deliveries`}` : 'Choose deliveries' }}</UButton>
      </template>
    </section>
  </div>
</template>

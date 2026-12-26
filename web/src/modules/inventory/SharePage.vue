<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, put } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import { fairly, inOrder } from './share'

interface Row { id: string; order: string | null; contact: string | null; date: string; urgent: boolean; quantity: string; promised: string; picked: string }
interface Place { id: string; name: string; free: string; rows: Row[] }
interface Sharing { name: string; unit: string; decimals: number; places: Place[] }

const route = useRoute()
const id = computed(() => String(route.params.item))
const queries = useQueryClient()
const { data, error } = useQuery({ queryKey: computed(() => ['stock-share', id.value]), queryFn: () => get<Sharing>(`/api/inventory/items/${id.value}/share`), refetchOnWindowFocus: false })
const chosen = ref('')
const place = computed(() => data.value?.places.find((p) => p.id === chosen.value) ?? data.value?.places[0])
const amounts = reactive<Record<string, number | ''>>({})
watch(place, (p) => p?.rows.forEach((r) => (amounts[r.id] = Number(r.promised))), { immediate: true })
const wanted = computed(() => (place.value?.rows ?? []).map((r) => ({ wanted: Number(r.quantity), least: Number(r.picked) })))
const given = computed(() => (place.value?.rows ?? []).reduce((sum, r) => sum + Number(amounts[r.id] || 0), 0))
const left = computed(() => Number((Number(place.value?.free ?? 0) - given.value).toFixed(6)))
const busy = ref(false)

function fill(how: typeof fairly) {
  how(wanted.value, Number(place.value!.free), data.value!.decimals).forEach((n, i) => (amounts[place.value!.rows[i]!.id] = n))
}
async function save() {
  busy.value = true
  await attempt(() => put(`/api/inventory/items/${id.value}/share`, { warehouse: place.value!.id, shares: place.value!.rows.map((r) => ({ delivery: r.id, quantity: Number(amounts[r.id] || 0) })) }), 'Shared out')
  busy.value = false
  await queries.invalidateQueries({ queryKey: ['stock-share'] })
  await queries.invalidateQueries({ queryKey: ['stock'] })
}
</script>

<template>
  <div class="mx-auto max-w-4xl space-y-6">
    <PageHeader :title="data ? `Share out ${data.name}` : 'Share out'" />
    <p v-if="error" class="text-bad">{{ error.message }}</p>
    <p v-else-if="data && !place" class="text-quiet">No delivery waits for this item.</p>
    <template v-else-if="data && place">
      <p class="text-quiet">When there is not enough for everybody, decide here who gets how much. Goods that arrive later go to urgent deliveries first, then to the oldest.</p>
      <label v-if="data.places.length > 1" class="block max-w-xs text-sm">Warehouse
        <select v-model="chosen" class="input mt-1 w-full"><option value="" hidden>{{ place.name }}</option><option v-for="p in data.places" :key="p.id" :value="p.id">{{ p.name }}</option></select>
      </label>
      <div class="flex flex-wrap items-center justify-between gap-3">
        <p><strong class="text-2xl font-semibold tabular-nums">{{ formatNumber(place.free) }}</strong> <span class="text-quiet">{{ data.unit }} to share in {{ place.name }}</span></p>
        <div class="flex flex-wrap gap-2">
          <UButton color="neutral" variant="outline" @click="fill(fairly)">Same share for all</UButton>
          <UButton color="neutral" variant="outline" @click="fill(inOrder)">First in the list first</UButton>
        </div>
      </div>
      <form class="panel" @submit.prevent="save">
        <ul class="divide-y divide-line">
          <li v-for="r in place.rows" :key="r.id" class="flex flex-wrap items-center justify-between gap-x-4 gap-y-2 p-4">
            <div class="min-w-0"><RouterLink class="link font-medium break-words" :to="`/r/inventory.delivery/${r.id}`">{{ r.contact ?? 'Delivery' }}</RouterLink> <UBadge v-if="r.urgent" color="neutral" variant="outline">Urgent</UBadge>
              <p class="text-sm text-quiet">{{ r.order ? `${r.order}, ` : '' }}{{ formatDate(r.date) }}<template v-if="Number(r.picked)">, {{ formatNumber(r.picked) }} picked</template></p></div>
            <label class="flex items-center gap-2 text-sm"><input v-model="amounts[r.id]" type="number" min="0" :max="r.quantity" step="any" class="input w-28 text-right" :aria-label="`For ${r.contact ?? 'this delivery'}`" /><span class="w-24 text-quiet tabular-nums">of {{ formatNumber(r.quantity) }}</span></label>
          </li>
        </ul>
        <div class="flex flex-wrap items-center justify-between gap-3 border-t border-line p-4">
          <p role="status" class="tabular-nums" :class="left < 0 ? 'text-bad' : 'text-quiet'">{{ left < 0 ? `${formatNumber(-left)} too many` : `${formatNumber(left)} not given to anybody` }}</p>
          <UButton type="submit" :loading="busy" :disabled="left < 0">Save</UButton>
        </div>
      </form>
    </template>
  </div>
</template>

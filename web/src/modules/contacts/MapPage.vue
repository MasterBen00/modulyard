<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { post } from '../../core/api'
import PageHeader from '../../core/ui/PageHeader.vue'
import PlaceMap from '../../core/ui/PlaceMap.vue'

interface Spot { contact: string; name: string; purpose: string; address: string; lat: string; lng: string }
type Pin = Spot extends infer S ? Omit<S & object, 'lat' | 'lng'> & { lat: number; lng: number; title: string } : never
const typed = ref('')
const search = ref('')
const who = ref('')
let timer = 0
watch(typed, () => { clearTimeout(timer); timer = window.setTimeout(() => { search.value = typed.value.trim() }, 300) })
const ask = computed(() => ({ search: search.value || null, filters: who.value ? [{ field: who.value, operator: 'is', value: true }] : [] }))
const { data, error } = useQuery({ queryKey: computed(() => ['contacts', 'map', ask.value]), queryFn: () => post<{ spots: Spot[]; missing: number; more: boolean }>('/api/contacts/map', ask.value), placeholderData: keepPreviousData })
const pins = computed(() => (data.value?.spots ?? []).map((s) => ({ ...s, lat: Number(s.lat), lng: Number(s.lng), title: `${s.name}, ${s.address}` }) as Pin))
const picked = ref<Pin[]>([])
watch(pins, () => { picked.value = [] })
const purposes: Record<string, string> = { BILLING: 'Billing', DELIVERY: 'Delivery', OFFICE: 'Office', HOME: 'Home', OTHER: 'Other' }
</script>

<template>
  <PageHeader title="Map of contacts" />
  <p v-if="error" role="alert" class="panel p-4 text-sm text-bad">{{ error.message }}</p>
  <template v-else>
    <div class="mb-3 flex flex-wrap items-end gap-3">
      <label class="text-sm"><span class="mb-1 block font-medium">Search</span><input v-model="typed" type="search" class="input w-64" placeholder="Name, code or phone"></label>
      <label class="text-sm"><span class="mb-1 block font-medium">Who</span><select v-model="who" class="input"><option value="">Everybody</option><option value="customer">Customers</option><option value="supplier">Suppliers</option></select></label>
      <p v-if="data" class="py-2 text-sm text-quiet" role="status">{{ pins.length === 1 ? '1 place' : `${pins.length} places` }}{{ data.more ? ', the first ones by name' : '' }}. {{ data.missing ? `${data.missing === 1 ? '1 contact has' : `${data.missing} contacts have`} no place yet.` : '' }}</p>
    </div>
    <div class="grid gap-4 lg:grid-cols-[minmax(0,1fr)_20rem]">
      <section class="panel overflow-hidden"><PlaceMap :dots="pins" :height="560" label="Map of contacts" @pick="picked = $event" /></section>
      <aside class="panel p-4 text-sm" aria-label="Chosen place" aria-live="polite">
        <p v-if="!pins.length" class="text-quiet">Nothing to show yet. Open a contact with an address and choose <strong>Find on the map</strong>, or type the latitude and longitude of the address.</p>
        <p v-else-if="!picked.length" class="text-quiet">Choose a point to see who is there. Drag the map to move it. Hold Ctrl and turn the wheel to come closer.</p>
        <ul v-else class="max-h-[520px] divide-y divide-line overflow-y-auto"><li v-for="(p, i) in picked" :key="i" class="py-2"><RouterLink class="link font-medium" :to="`/r/contacts.contact/${p.contact}`">{{ p.name }}</RouterLink><span class="block text-quiet">{{ purposes[p.purpose] }}: {{ p.address }}</span><a class="link text-xs" :href="`https://www.openstreetmap.org/directions?to=${p.lat}%2C${p.lng}`" target="_blank" rel="noopener noreferrer">Way there, on OpenStreetMap</a></li></ul>
      </aside>
    </div>
  </template>
</template>

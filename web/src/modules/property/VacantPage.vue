<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatMoney, formatNumber } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import { newWith } from '../../core/records/types'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'

interface Vacant { id: string; name: string; property: string; floor: string | null; kind: string; size: string | null; rooms: number | null; rent: string | null; from: string | null; empty: boolean; enquiries: number; about: string | null }
const days = ref(60)
const property = ref<string | null>(null)
/** The server never sends more at once. */
const MOST = 500
const { data, error } = useQuery({ queryKey: computed(() => ['property', 'vacant', days.value, property.value]), queryFn: () => get<Vacant[]>(`/api/property/vacant?days=${days.value}${property.value ? `&property=${property.value}` : ''}`), placeholderData: keepPreviousData })
const kinds: Record<string, string> = { HOME: 'Home', SHOP: 'Shop', OFFICE: 'Office', PARKING: 'Parking', STORE: 'Store room' }
const facts = (u: Vacant) => [kinds[u.kind], u.floor && (/^\d+$/.test(u.floor) ? `floor ${u.floor}` : u.floor), u.size && `${formatNumber(u.size)} m²`, u.rooms && `${u.rooms} ${u.rooms === 1 ? 'room' : 'rooms'}`].filter(Boolean).join(', ')
</script>

<template>
  <PageHeader title="Empty units" note="Units to let now, and those whose tenant leaves without a next one.">
    <label class="flex items-center gap-2 text-sm text-quiet">Free within<select v-model="days" class="input w-auto"><option :value="0">Today</option><option :value="30">30 days</option><option :value="60">60 days</option><option :value="180">180 days</option></select></label>
  </PageHeader>
  <div class="mb-4 max-w-sm"><LinkInput id="vacant-property" v-model="property" link-to="property.property" name="Only in this property" placeholder="All properties. Type to choose one" /></div>
  <p v-if="data && data.length >= MOST" class="mb-4 text-sm text-quiet">These are the first {{ MOST }}. Choose a property to see all of its units.</p>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-64 rounded-xl" aria-label="Loading" />
  <div v-else-if="!data.length" class="panel p-10 text-center text-quiet"><UIcon name="i-lucide-party-popper" class="mx-auto mb-2 size-8 text-brand" /><p>Everything is let.</p></div>
  <ul v-else class="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
    <li v-for="u in data" :key="u.id" class="panel flex flex-col p-4 text-sm">
      <div class="flex items-start justify-between gap-3"><h2 class="min-w-0 text-base font-semibold"><RouterLink class="hover:underline" :to="`/r/property.unit/${u.id}`">{{ u.name }}</RouterLink><span class="block text-sm font-normal text-quiet">{{ u.property }}</span></h2><UBadge :color="u.empty ? 'success' : 'neutral'" variant="subtle">{{ u.empty ? 'Free now' : `From ${formatDate(u.from)}` }}</UBadge></div>
      <p class="mt-2">{{ facts(u) }}</p>
      <p v-if="u.about" class="mt-1 line-clamp-3 text-quiet">{{ u.about }}</p>
      <div class="mt-auto flex items-end justify-between gap-3 pt-4"><p><span class="text-lg font-semibold tabular-nums">{{ u.rent ? formatMoney(u.rent) : 'No rent yet' }}</span><span v-if="u.enquiries" class="block text-xs text-quiet">{{ u.enquiries }} {{ u.enquiries === 1 ? 'enquiry' : 'enquiries' }}</span></p><UButton v-if="can('property.enquiry.create')" color="neutral" variant="outline" icon="i-lucide-plus" :aria-label="`Add an enquiry for ${u.name}`" :to="newWith('property.enquiry', { unitId: u.id }, { unitId: u.name })">Enquiry</UButton></div>
    </li>
  </ul>
</template>

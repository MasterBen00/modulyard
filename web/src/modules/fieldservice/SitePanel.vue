<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, put } from '../../core/api'
import { formatMoment } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PlaceMap from '../../core/ui/PlaceMap.vue'
import { attempt, toast } from '../../core/ui/toast'
import { STATES, wayTo } from './kit'

/** What stands at this place, what was done there, and where it is. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Found { name: string; lat: string; lng: string }
const client = useQueryClient()
const v = computed(() => props.record.values)
const here = { filters: [{ field: 'siteId', operator: 'is', value: props.record.id }], size: 20 }
const { data: machines } = useQuery({ queryKey: ['side', 'fieldservice.equipment', props.record.id], queryFn: () => post<{ rows: Rec[] }>('/api/records/fieldservice.equipment/find', here), enabled: can('fieldservice.equipment.view') })
const { data: visits } = useQuery({ queryKey: ['side', 'fieldservice.visit', props.record.id], queryFn: () => post<{ rows: Rec[] }>('/api/records/fieldservice.visit/find', { ...here, sort: '-number' }), enabled: can('fieldservice.visit.view') })
const { data: setup } = useQuery({ queryKey: ['map'], queryFn: () => get<{ streets: boolean; find: boolean }>('/api/map'), staleTime: Infinity })
const dots = computed(() => (v.value.lat != null && v.value.lng != null ? [{ lat: Number(v.value.lat), lng: Number(v.value.lng), title: String(v.value.name) }] : []))
const way = computed(() => wayTo({ lat: (v.value.lat as string) ?? null, lng: (v.value.lng as string) ?? null, address: (v.value.address as string) ?? null }))
const found = ref<Found[] | null>(null)
const busy = ref(false)
async function find() { busy.value = true; await attempt(async () => { found.value = await post<Found[]>('/api/map/find', { text: v.value.address }) }); busy.value = false }
const choose = (f: Found) => attempt(async () => { await put(`/api/records/${props.type.key}/${props.record.id}`, { version: props.record.version, values: { lat: f.lat, lng: f.lng } }); found.value = null; await client.invalidateQueries(); toast('The place is saved') })
</script>

<template>
  <section class="panel overflow-hidden text-sm" aria-label="On the map"><div class="flex items-center justify-between gap-2 p-4 pb-2"><h2 class="font-semibold">Where it is</h2><a v-if="way" :href="way" target="_blank" rel="noopener" class="link">The way there</a></div><PlaceMap v-if="dots.length" :dots="dots" :height="200" label="This place" /><div v-if="setup?.find && type.canEdit && !record.archived && v.address" class="p-4 pt-2"><UButton size="sm" color="neutral" variant="outline" :loading="busy" @click="find">{{ dots.length ? 'Find again' : 'Find on the map' }}</UButton></div><p v-else-if="!dots.length" class="px-4 pb-4 text-quiet">Write down its latitude and longitude to see it on the map of the planning board.</p></section>
  <section class="panel p-4 text-sm" aria-label="Equipment here"><div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Equipment here</h2><RouterLink v-if="can('fieldservice.equipment.create') && !record.archived" :to="newWith('fieldservice.equipment', { siteId: record.id }, { siteId: String(v.name) })" class="link">Add</RouterLink></div><p v-if="machines && !machines.rows.length" class="mt-2 text-quiet">Nothing is written down yet.</p><ul class="mt-2 divide-y divide-line"><li v-for="m in machines?.rows" :key="m.id" class="py-2"><RouterLink :to="`/r/fieldservice.equipment/${m.id}`" class="link">{{ m.values.name }}</RouterLink><span class="block text-quiet">{{ [m.values.brand, m.values.model, m.values.spot].filter(Boolean).join(', ') }}</span></li></ul></section>
  <section class="panel p-4 text-sm" aria-label="Visits here"><div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Visits here</h2><RouterLink v-if="can('fieldservice.visit.create') && !record.archived" :to="newWith('fieldservice.visit', { siteId: record.id }, { siteId: String(v.name) })" class="link">New visit</RouterLink></div><p v-if="visits && !visits.rows.length" class="mt-2 text-quiet">Nobody was here yet.</p><ul class="mt-2 divide-y divide-line"><li v-for="x in visits?.rows" :key="x.id" class="py-2"><RouterLink :to="`/r/fieldservice.visit/${x.id}`" class="link">{{ x.values.number }}</RouterLink><span class="text-quiet">, {{ STATES[String(x.values.state)]?.toLowerCase() }}{{ x.values.startsAt ? `, ${formatMoment(x.values.startsAt as string)}` : '' }}</span><span v-if="x.values.found" class="line-clamp-2">{{ x.values.found }}</span></li></ul></section>
  <ModalDialog v-if="found" title="Which one is it?" @close="found = null"><p class="text-sm text-quiet">{{ v.address }}</p><p v-if="!found.length" class="mt-3 text-sm">Nothing was found. Make the address shorter, or type its latitude and longitude yourself.</p><ul v-else class="mt-3 divide-y divide-line border-y border-line"><li v-for="f in found" :key="f.lat + f.lng" class="flex items-center justify-between gap-3 py-2 text-sm"><span>{{ f.name }}</span><UButton size="sm" :aria-label="`Choose ${f.name}`" @click="choose(f)">Choose</UButton></li></ul></ModalDialog>
</template>

<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, put } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PlaceMap from '../../core/ui/PlaceMap.vue'
import { attempt, toast } from '../../core/ui/toast'

/** Where the addresses are. Somebody chooses the right one, because a service that guesses can be wrong. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Line { id: string; line1: string; line2?: string; city?: string; upazila?: string; district?: string; postcode?: string; countryCode?: string; lat?: string | null; lng?: string | null }
interface Found { name: string; lat: string; lng: string }
const client = useQueryClient()
const lines = computed(() => (props.record.values.addresses as unknown as Line[] | undefined) ?? [])
const text = (l: Line) => [l.line1, l.line2, l.city, l.upazila, l.district, l.postcode, l.countryCode].filter(Boolean).join(', ')
const pins = computed(() => lines.value.filter((l) => l.lat != null && l.lng != null).map((l) => ({ lat: Number(l.lat), lng: Number(l.lng), title: text(l) })))
const { data: setup } = useQuery({ queryKey: ['map'], queryFn: () => get<{ streets: boolean; find: boolean; credit: string }>('/api/map'), staleTime: Infinity })
const mayFind = computed(() => setup.value?.find && props.type.canEdit && !props.record.archived)
const busy = ref('')
const choosing = ref<{ line: Line; found: Found[] } | null>(null)
async function find(line: Line) {
  busy.value = line.id
  await attempt(async () => { choosing.value = { line, found: await post<Found[]>('/api/map/find', { text: text(line) }) } })
  busy.value = ''
}
async function choose(place: Found) {
  const line = choosing.value!.line
  await attempt(async () => {
    await put(`/api/records/${props.type.key}/${props.record.id}`, { version: props.record.version, values: { addresses: lines.value.map((l) => (l.id === line.id ? { ...l, lat: place.lat, lng: place.lng } : l)) } })
    choosing.value = null
    await client.invalidateQueries()
    toast('The place is saved')
  })
}
</script>

<template>
  <section v-if="pins.length || (lines.length && mayFind)" class="panel overflow-hidden text-sm" aria-label="On the map">
    <h2 class="flex items-center gap-2 p-4 pb-2 font-semibold"><UIcon name="i-lucide-map-pin" class="size-4 text-quiet" />On the map</h2>
    <PlaceMap v-if="pins.length" :dots="pins" :height="220" label="Addresses of this contact" />
    <ul v-if="mayFind" class="divide-y divide-line px-4"><li v-for="l in lines" :key="l.id" class="flex items-center justify-between gap-3 py-2"><span class="min-w-0">{{ text(l) }}<span v-if="l.lat == null" class="block text-xs text-quiet">No place yet</span></span><UButton color="neutral" variant="outline" size="sm" :loading="busy === l.id" @click="find(l)">{{ l.lat == null ? 'Find on the map' : 'Find again' }}</UButton></li></ul>
    <ModalDialog v-if="choosing" title="Which one is it?" @close="choosing = null">
      <p class="text-sm text-quiet">{{ text(choosing.line) }}</p>
      <p v-if="!choosing.found.length" class="mt-3 text-sm">Nothing was found. Make the address shorter, or type its latitude and longitude yourself.</p>
      <ul v-else class="mt-3 divide-y divide-line border-y border-line"><li v-for="f in choosing.found" :key="f.lat + f.lng" class="flex items-center justify-between gap-3 py-2 text-sm"><span>{{ f.name }}</span><UButton size="sm" :aria-label="`Choose ${f.name}`" @click="choose(f)">Choose</UButton></li></ul>
    </ModalDialog>
  </section>
</template>

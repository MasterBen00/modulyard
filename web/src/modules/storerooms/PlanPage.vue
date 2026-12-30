<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get } from '../../core/api'
import { formatDate, formatMoney, formatNumber, today } from '../../core/format'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import RentDialog from './RentDialog.vue'
import { LOOKS, ROOMS, SIZES, across, many, type Plan, type Room } from './kit'
import { useRefresh } from './side'

/** Every room where it stands, in the colour of its state. A free one is rented with a click. */
const route = useRoute()
const router = useRouter()
const refresh = useRefresh()
const day = ref(today())
const house = ref(typeof route.query.house === 'string' ? route.query.house : '')
const { data: p, error } = useQuery({ queryKey: computed(() => ['storerooms', 'plan', house.value, day.value]), queryFn: () => get<Plan>(`/api/storerooms/plan?day=${day.value}${house.value ? `&house=${house.value}` : ''}`), enabled: computed(() => !!day.value), placeholderData: keepPreviousData })
watch(house, (h) => void router.replace({ query: h ? { house: h } : {} }))
const only = ref('')
const size = ref('')
const seen = (r: Room) => (!only.value || r.state === only.value) && (!size.value || r.size === size.value)
const count = (state: string) => p.value?.rooms.filter((r) => r.state === state).length ?? 0
const free = computed(() => count('FREE') + count('COMING'))
const renting = ref<Room | null>(null)
const desk = can('storerooms.desk.work')
function open(r: Room) {
  if (r.contract) void router.push(`/r/storerooms.contract/${r.contract}`)
  else if (desk && r.state === 'FREE') renting.value = r
  else void router.push(`/r/storerooms.room/${r.id}`)
}
const about = (r: Room) => [r.name, ROOMS[r.state], r.customer].filter(Boolean).join(', ')
</script>

<template>
  <PageHeader title="Plan of the rooms" :note="p?.rooms.length ? `${free} of ${many(p.rooms.length, 'room')} free` : undefined" />
  <p v-if="error && !p" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!p" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <p v-else-if="!p.houses.length" class="panel p-4 text-sm">There is no house yet. <RouterLink to="/r/storerooms.house/new" class="link">Add the first one.</RouterLink></p>
  <template v-else>
    <div class="mb-4 flex flex-wrap items-center gap-3 text-sm"><select v-if="p.houses.length > 1" class="input w-auto" aria-label="House" :value="p.house" @change="house = ($event.target as HTMLSelectElement).value"><option v-for="h in p.houses" :key="h.id" :value="h.id">{{ h.name }}</option></select><b v-else>{{ p.houses[0]!.name }}</b><input v-model="day" type="date" class="input w-40" aria-label="Day" required><select v-model="size" class="input w-auto" aria-label="Size"><option value="">Every size</option><option v-for="(t, k) in SIZES" :key="k" :value="k">{{ t }}</option></select></div>
    <div class="mb-4 flex flex-wrap gap-2 text-xs" role="group" aria-label="Show only"><template v-for="(t, k) in ROOMS" :key="k"><button v-if="count(k)" type="button" class="rounded-md border px-2 py-1" :class="[LOOKS[k], only && only !== k && 'opacity-40']" :aria-pressed="only === k" @click="only = only === k ? '' : k">{{ t }} <b class="tabular-nums">{{ count(k) }}</b></button></template></div>
    <p v-if="!p.floors.length" class="panel p-4 text-sm">This house has no floor yet. <RouterLink to="/r/storerooms.floor/new" class="link">Add one.</RouterLink></p>
    <section v-for="f in p.floors" :key="f.id" class="panel mb-4 min-w-0 p-4 text-sm" :aria-label="f.name"><h2 class="pb-3 font-semibold"><RouterLink :to="`/r/storerooms.floor/${f.id}`" class="hover:text-brand">{{ f.name }}</RouterLink></h2>
      <p v-if="!p.rooms.some((r) => r.floor === f.id)" class="text-quiet">No rooms here yet.</p>
      <div v-else class="overflow-x-auto pb-1"><div class="grid gap-2" :style="{ gridTemplateColumns: `repeat(${across(p.rooms.filter((r) => r.floor === f.id))}, minmax(7.5rem, 1fr))` }">
        <button v-for="r in p.rooms.filter((x) => x.floor === f.id)" :key="r.id" type="button" class="min-h-24 min-w-0 rounded-md border-2 p-2 text-left leading-tight transition-opacity" :class="[LOOKS[r.state], !seen(r) && 'opacity-25']" :style="{ gridRow: r.row, gridColumn: r.column }" :aria-label="about(r)" @click="open(r)"><span class="flex justify-between gap-1"><b>{{ r.name }}</b><span class="text-xs">{{ formatNumber(r.area) }} m²</span></span><span class="block truncate text-xs">{{ r.customer ?? (r.state === 'TAKEN' ? ROOMS.TAKEN : r.state === 'FREE' ? formatMoney(r.price) : ROOMS[r.state]) }}</span><span v-if="r.until || r.from" class="block text-xs">{{ r.until ? `until ${formatDate(r.until)}` : `from ${formatDate(r.from)}` }}</span><span v-else-if="r.features.length" class="block truncate text-xs text-quiet">{{ r.features.join(', ') }}</span></button></div></div></section>
    <RentDialog v-if="renting" :room="renting" :day="day" @close="renting = null" @done="(id) => { renting = null; refresh(); router.push(`/r/storerooms.contract/${id}`) }" />
  </template>
</template>

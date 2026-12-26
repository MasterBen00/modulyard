<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { useIntervalFn } from '@vueuse/core'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoment, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import type { One, Rec } from '../../core/records/types'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import { note, STATES, type Visit } from './docks'

const client = useQueryClient()
const { data: warehouses } = useQuery({ queryKey: ['list', 'inventory.warehouse', 'docks'], queryFn: () => post<{ rows: Rec[] }>('/api/records/inventory.warehouse/find', { size: 1 }).then((r) => r.rows) })
// It is in the address, so the screen at a gate can keep its own warehouse.
const route = useRoute(), router = useRouter()
const warehouse = ref<string | null>(String(route.query.warehouse ?? ''))
const label = ref('')
watch(warehouses, async (all) => {
  if (!warehouse.value && all?.length) warehouse.value = all[0]!.id
  if (warehouse.value) label.value = warehouse.value === all?.[0]?.id ? String(all[0]!.values.name) : String((await get<One>(`/api/records/inventory.warehouse/${warehouse.value}`)).record.values.name)
}, { immediate: true })
watch(warehouse, (id) => { if (id && id !== route.query.warehouse) router.replace({ query: { warehouse: id } }) })
const date = ref(today())
const { data, error } = useQuery({
  queryKey: computed(() => ['inventory', 'docks', warehouse.value, date.value]), enabled: computed(() => !!warehouse.value && !!date.value), refetchInterval: 30_000,
  queryFn: () => get<{ doors: { id: string; name: string; use: string }[]; visits: Visit[] }>(`/api/inventory/docks?warehouse=${warehouse.value}&date=${date.value}`),
})
const now = ref(Date.now())
useIntervalFn(() => (now.value = Date.now()), 30_000)
function move(days: number) {
  const day = new Date(`${date.value}T12:00:00Z`)
  day.setUTCDate(day.getUTCDate() + days)
  date.value = day.toISOString().slice(0, 10)
}
const time = (moment: string) => formatMoment(moment).split(', ').at(-1)
const NEXT: Partial<Record<Visit['state'], { action: string; title: string }>> = { PLANNED: { action: 'arrive', title: 'It is here' }, ARRIVED: { action: 'start', title: 'Begin' } }
const act = (visit: Visit, action: string) => attempt(async () => {
  await post(`/api/records/inventory.dock_visit/${visit.id}/actions/${action}`)
  await client.invalidateQueries({ queryKey: ['inventory', 'docks'] })
})
</script>

<template>
  <PageHeader title="Loading doors" note="Which vehicle stands where, and when.">
    <UButton v-if="can('inventory.dock_visit.create')" to="/r/inventory.dock_visit/new">New visit</UButton>
  </PageHeader>
  <div class="mb-5 flex flex-wrap items-center gap-2">
    <div class="w-full sm:w-64"><LinkInput :key="label" v-model="warehouse" link-to="inventory.warehouse" :label="label" name="Warehouse" @picked="label = $event?.label ?? label" /></div>
    <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Day before" @click="move(-1)" />
    <input v-model="date" type="date" class="input w-auto" aria-label="Day" />
    <UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Day after" @click="move(1)" />
  </div>
  <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-64 w-full rounded-xl" aria-label="Loading" />
  <div v-else-if="!data.doors.length" class="panel p-6 text-sm text-quiet">This warehouse has no loading doors yet. <RouterLink v-if="can('inventory.dock.create')" class="link" to="/r/inventory.dock/new">Add the first one</RouterLink></div>
  <div v-else class="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
    <section v-for="d in data.doors" :key="d.id" class="panel" :aria-label="d.name">
      <h2 class="border-b border-line px-4 py-3 font-semibold">{{ d.name }}<span v-if="d.use !== 'BOTH'" class="ml-2 text-sm font-normal text-quiet">{{ d.use === 'IN' ? 'Only coming' : 'Only leaving' }}</span></h2>
      <ul class="divide-y divide-line">
        <li v-for="v in data.visits.filter((x) => x.dock === d.id)" :key="v.id" class="px-4 py-3 text-sm">
          <div class="flex items-start justify-between gap-3">
            <RouterLink :to="`/r/inventory.dock_visit/${v.id}`" class="min-w-0 hover:text-brand"><span class="font-medium tabular-nums">{{ time(v.startsAt) }}</span> {{ v.contact ?? v.vehicle ?? v.number }}</RouterLink>
            <UBadge :color="STATES[v.state].color" variant="subtle" class="shrink-0">{{ STATES[v.state].title }}</UBadge>
          </div>
          <p class="mt-0.5 text-quiet"><UIcon :name="v.purpose === 'IN' ? 'i-lucide-package-open' : 'i-lucide-truck'" class="mr-1 inline-block align-[-2px]" />{{ v.purpose === 'IN' ? 'Brings goods' : 'Takes goods' }}, {{ v.minutes }} minutes<template v-if="v.contact && v.vehicle">, {{ v.vehicle }}</template><template v-if="v.purpose === 'OUT' && v.papers">, {{ v.loaded }} of {{ v.papers }} loaded</template></p>
          <p v-if="note(v, now)" class="mt-0.5 text-warning">{{ note(v, now) }}</p>
          <div v-if="can('inventory.dock_visit.edit')" class="mt-2 flex gap-2 empty:hidden">
            <UButton v-if="NEXT[v.state]" size="sm" color="neutral" variant="outline" @click="act(v, NEXT[v.state]!.action)">{{ NEXT[v.state]!.title }}</UButton>
            <UButton v-if="v.state === 'WORKING' && v.purpose === 'OUT' && v.papers" size="sm" color="neutral" variant="outline" :to="`/inventory/docks/${v.id}/load`">Load</UButton>
            <UButton v-if="v.state === 'WORKING'" size="sm" color="neutral" variant="outline" @click="act(v, 'finish')">It left</UButton>
          </div>
        </li>
        <li v-if="!data.visits.some((x) => x.dock === d.id)" class="px-4 py-3 text-sm text-quiet">Free all day</li>
      </ul>
    </section>
  </div>
</template>

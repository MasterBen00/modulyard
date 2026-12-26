<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoment } from '../../core/format'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt, toast } from '../../core/ui/toast'
import { useRefresh } from './kit'

interface Guest { id: string; name: string; unit: string; property: string; why: string | null; vehicle: string | null; people: number; state: 'WAITING' | 'APPROVED' | 'REFUSED' | 'INSIDE'; approvedBy: string | null; cameAt: string | null }
const refresh = useRefresh()
// Somebody at the gate waits for the answer of the resident, so look often.
const { data, error } = useQuery({ queryKey: ['property', 'gate'], queryFn: () => get<Guest[]>('/api/property/gate'), refetchInterval: 10_000 })
const search = ref('')
const found = computed(() => (data.value ?? []).filter((g) => [g.name, g.unit, g.vehicle ?? ''].some((t) => t.toLowerCase().includes(search.value.trim().toLowerCase()))))
const groups = computed(() => [
  { title: 'Waiting for an answer', list: found.value.filter((g) => g.state === 'WAITING') }, { title: 'May come in', list: found.value.filter((g) => g.state === 'APPROVED') },
  { title: 'Inside', list: found.value.filter((g) => g.state === 'INSIDE') }, { title: 'Refused', list: found.value.filter((g) => g.state === 'REFUSED') },
].filter((g) => g.list.length))
// A part of the number plate is enough to see whose car it is.
interface Vehicle { id: string; plate: string; unit: string; property: string; holder: string | null; about: string | null; space: string | null; valid: boolean }
const plate = computed(() => search.value.replace(/[^\p{L}\p{N}]/gu, ''))
const { data: vehicles } = useQuery({ queryKey: computed(() => ['property', 'vehicles', plate.value]), queryFn: () => get<Vehicle[]>(`/api/property/vehicles?plate=${encodeURIComponent(plate.value)}`), enabled: computed(() => plate.value.length > 1 && can('property.vehicle_pass.view')) })
const busy = ref('')
const done: Record<string, string> = { ask: 'The resident was asked', approve: 'Approved', refuse: 'Refused', in: 'Came in', out: 'Left' }
async function act(g: Guest, action: string) {
  busy.value = g.id + action
  await attempt(async () => {
    await post(`/api/records/property.visitor/${g.id}/actions/${action}`)
    toast(`${g.name}: ${done[action]}`)
  })
  await refresh()
  busy.value = ''
}
const buttons = { WAITING: [['ask', 'Ask the resident'], ['approve', 'Approve'], ['refuse', 'Refuse']], APPROVED: [['in', 'Came in']], INSIDE: [['out', 'Left']], REFUSED: [] } as Record<Guest['state'], [string, string][]>
</script>

<template>
  <PageHeader title="Gate" note="Who is expected today, and who is inside."><UButton v-if="can('property.visitor.create')" icon="i-lucide-user-plus" to="/r/property.visitor/new">New visitor</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-64 rounded-xl" aria-label="Loading" />
  <template v-else>
    <input v-model="search" type="search" class="input mb-5 max-w-md" placeholder="Name, unit or vehicle" aria-label="Find a visitor or a vehicle" />
    <section v-if="plate.length > 1 && vehicles?.length" class="mb-6" aria-label="Vehicles with a pass">
      <h2 class="mb-2 font-semibold">Vehicles with a pass</h2>
      <ul class="panel divide-y divide-line"><li v-for="v in vehicles" :key="v.id" class="flex flex-wrap items-center justify-between gap-3 p-4 text-sm"><div class="min-w-0"><RouterLink class="link text-base" :to="`/r/property.vehicle_pass/${v.id}`">{{ v.plate }}</RouterLink><p>{{ v.unit }}, {{ v.property }}<span class="text-quiet">{{ [v.holder, v.about, v.space && `space ${v.space}`].filter(Boolean).map((t) => `, ${t}`).join('') }}</span></p></div><span :class="v.valid ? 'text-success' : 'text-bad'">{{ v.valid ? 'Valid' : 'Not valid today' }}</span></li></ul>
    </section>
    <div v-if="!groups.length" class="panel p-10 text-center text-quiet"><UIcon name="i-lucide-shield-check" class="mx-auto mb-2 size-8 text-brand" /><p>{{ search ? 'Nobody found.' : 'Nobody is expected today.' }}</p></div>
    <section v-for="g in groups" :key="g.title" class="mb-6" :aria-label="g.title">
      <h2 class="mb-2 font-semibold">{{ g.title }} <span class="font-normal text-quiet">{{ g.list.length }}</span></h2>
      <ul class="panel divide-y divide-line">
        <li v-for="v in g.list" :key="v.id" class="flex flex-wrap items-center justify-between gap-3 p-4 text-sm">
          <div class="min-w-0"><RouterLink class="link text-base" :to="`/r/property.visitor/${v.id}`">{{ v.name }}</RouterLink><p>{{ v.unit }}, {{ v.property }}<span class="text-quiet">{{ v.why ? `, ${v.why}` : '' }}{{ v.vehicle ? `, ${v.vehicle}` : '' }}{{ v.people > 1 ? `, ${v.people} people` : '' }}</span></p><p v-if="v.approvedBy" class="text-xs text-quiet">Approved by {{ v.approvedBy }}{{ v.cameAt ? `, came in ${formatMoment(v.cameAt)}` : '' }}</p></div>
          <div v-if="can('property.visitor.edit')" class="flex flex-wrap gap-2"><UButton v-for="[key, title] in buttons[v.state]" :key="key" :color="key === 'in' || key === 'approve' ? 'primary' : 'neutral'" :variant="key === 'in' || key === 'approve' ? 'solid' : 'outline'" class="min-h-11" :aria-label="`${title}, ${v.name}`" :loading="busy === v.id + key" @click="act(v, key)">{{ title }}</UButton></div>
        </li>
      </ul>
    </section>
  </template>
</template>

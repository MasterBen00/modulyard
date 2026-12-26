<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatDate } from '../../core/format'
import { newWith } from '../../core/records/types'
import { can, company } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { dayOf, states, type Visit } from './visits'

/** Who visits whom in the next seven days, and what still needs a person or a time. */
interface Board { from: string; today: string; visits: Visit[]; open: Visit[]; people: { id: string; name: string }[] }
const from = ref('')
const { data, error } = useQuery({ queryKey: computed(() => ['list', 'visits', from.value]), queryFn: () => get<Board>(`/api/m/helpdesk/visits${from.value ? `?from=${from.value}` : ''}`), placeholderData: keepPreviousData, refetchInterval: 60_000 })
const shift = (day: string, by: number) => { const d = new Date(`${day}T12:00:00Z`); d.setUTCDate(d.getUTCDate() + by); return d.toISOString().slice(0, 10) }
const days = computed(() => (data.value ? Array.from({ length: 7 }, (_, i) => shift(data.value!.from, i)) : []))
const zone = computed(() => company.value?.timeZone)
const time = (v: Visit) => new Intl.DateTimeFormat('en-GB', { timeZone: zone.value, hour: '2-digit', minute: '2-digit' }).format(new Date(v.startsAt!))
const on = (day: string, person: string) => data.value!.visits.filter((v) => v.memberId === person && dayOf(v.startsAt!) === day)
const people = computed(() => data.value?.people.filter((p) => data.value!.visits.some((v) => v.memberId === p.id)) ?? [])
const free = computed(() => data.value?.people.filter((p) => !people.value.includes(p)) ?? [])
const tone = (v: Visit) => (v.state === 'DONE' ? 'border-success/40 bg-success/10' : v.state === 'PLANNED' ? 'border-line bg-panel' : 'border-brand/40 bg-brand/10')
</script>

<template>
  <PageHeader title="Visit plan" note="Who goes where in the next seven days.">
    <UButton v-if="can('helpdesk.visit.create')" to="/r/helpdesk.visit/new" icon="i-lucide-plus">New visit</UButton>
  </PageHeader>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-96 rounded-xl" aria-label="Loading" />
  <div v-else class="space-y-5 text-sm">
    <div class="flex items-center gap-2"><UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Seven days earlier" @click="from = shift(data.from, -7)" /><UButton color="neutral" variant="outline" @click="from = ''">Today</UButton><UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Seven days later" @click="from = shift(data.from, 7)" /><span class="ml-2 font-medium">{{ formatDate(data.from) }} to {{ formatDate(shift(data.from, 6)) }}</span></div>
    <section v-if="data.open.length" class="panel p-4" aria-label="Not planned yet"><h2 class="mb-2 font-semibold">Needs a person or a time</h2><ul class="flex flex-wrap gap-2"><li v-for="v in data.open" :key="v.id" class="max-w-full"><RouterLink :to="`/r/helpdesk.visit/${v.id}`" class="block max-w-72 rounded-xl border border-line px-3 py-2 hover:border-edge"><span class="block truncate font-medium">{{ v.title }}</span><span class="block truncate text-quiet">{{ v.member ?? 'Nobody yet' }}{{ v.customer ? `, ${v.customer}` : '' }}</span></RouterLink></li></ul></section>
    <div v-if="people.length" class="panel overflow-x-auto">
      <table class="w-full min-w-4xl table-fixed"><thead><tr class="border-b border-line text-left text-quiet"><th class="w-36 px-3 py-2 font-medium">Person</th><th v-for="d in days" :key="d" class="px-2 py-2 font-medium" :class="d === data.today && 'text-brand'">{{ new Date(`${d}T12:00:00Z`).toLocaleDateString('en-GB', { weekday: 'short', day: 'numeric', month: 'short', timeZone: 'UTC' }) }}</th></tr></thead>
        <tbody class="divide-y divide-line"><tr v-for="p in people" :key="p.id" class="align-top"><th scope="row" class="px-3 py-3 text-left font-medium break-words">{{ p.name }}</th>
          <td v-for="d in days" :key="d" class="px-1 py-2"><ul class="space-y-1.5"><li v-for="v in on(d, p.id)" :key="v.id"><RouterLink :to="`/r/helpdesk.visit/${v.id}`" class="block rounded-lg border px-2 py-1.5 hover:border-edge" :class="tone(v)" :title="states[v.state]"><span class="block font-medium tabular-nums">{{ time(v) }}</span><span class="block truncate">{{ v.title }}</span><span v-if="v.customer" class="block truncate text-quiet">{{ v.customer }}</span></RouterLink></li></ul></td></tr></tbody></table>
    </div>
    <p v-else class="panel p-8 text-center text-quiet">Nothing is planned in these days.</p>
    <p v-if="free.length && can('helpdesk.visit.create')" class="text-quiet">Nothing planned for <template v-for="(p, i) in free.slice(0, 12)" :key="p.id">{{ i ? ', ' : '' }}<RouterLink class="link" :to="newWith('helpdesk.visit', { memberId: p.id }, { memberId: p.name })">{{ p.name }}</RouterLink></template>.</p>
  </div>
</template>

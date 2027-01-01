<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, formatNumber, today } from '../../core/format'
import { newWith } from '../../core/records/types'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import ShowMore from '../../core/ui/ShowMore.vue'
import { useFirst } from '../../core/ui/first'
import { attempt } from '../../core/ui/toast'
import AssignDialog from './AssignDialog.vue'
import DayPlanDialog from './DayPlanDialog.vue'
import RouteCard from './RouteCard.vue'
import RouteMap from './RouteMap.vue'
import { count, kinds, useRefresh } from './stops'
import TakeOffDialog from './TakeOffDialog.vue'
import type { Board, Stop, Waiting } from './types'

/** Everything the office plans on one day: what has no driver yet, and who brings what. */
const route = useRoute()
const router = useRouter()
const refresh = useRefresh()
const day = computed(() => (/^\d{4}-\d{2}-\d{2}$/.test(String(route.query.day)) ? String(route.query.day) : today()))
const go = (day: string | undefined) => router.replace({ query: { ...route.query, day } })
const step = (by: number) => { const d = new Date(`${day.value}T00:00:00Z`); d.setUTCDate(d.getUTCDate() + by); void go(d.toISOString().slice(0, 10)) }
const { data, error } = useQuery({ queryKey: computed(() => ['delivery', 'board', day.value]), queryFn: () => get<Board>(`/api/delivery/board?date=${day.value}`), placeholderData: keepPreviousData, refetchInterval: 30_000 })
const past = computed(() => !!data.value && day.value < data.value.today)
const tab = ref<'plan' | 'routes' | 'map'>('plan')
const tabs = computed(() => [['plan', `To plan (${data.value?.waiting.length ?? 0})`], ['routes', `Routes (${data.value?.routes.length ?? 0})`], ['map', 'Map']] as const)

const room = computed(() => { const r = data.value?.room; return !r ? '' : !r.drivers ? 'No driver works' : `${count(r.jobs, 'job')}, and time for about ${count(r.most, 'stop')}` })
const search = ref('')
const area = ref('')
const listed = computed(() => (data.value?.waiting ?? []).filter((w) => (!area.value || w.area === area.value) && `${w.recipient} ${w.address} ${w.number}`.toLowerCase().includes(search.value.trim().toLowerCase())))
const ticked = ref<string[]>([])
const { shown: jobsShown, left: jobsLeft, more: moreJobs } = useFirst(listed, 100, () => [area.value, search.value])
const chosen = computed(() => (data.value?.waiting ?? []).filter((w) => ticked.value.includes(w.id)))
const areas = computed(() => [...new Map((data.value?.waiting ?? []).flatMap((w) => (w.area ? [[w.area, w.areaName!] as const] : []))).entries()])
const full = computed(() => (data.value?.areas ?? []).filter((a) => a.capacity !== null && a.jobs > a.capacity))
const idle = computed(() => (data.value?.drivers ?? []).filter((d) => !data.value!.routes.some((r) => r.driver === d.id)))
const openJob = (id: string) => router.push(`/r/delivery.job/${id}`)

const giving = ref<{ jobs: { id: string; number: string; recipient: string }[]; out?: boolean } | null>(null)
const takingOff = ref<{ stop: Stop; out: boolean } | null>(null)
const give = (jobs: Waiting[]) => (giving.value = { jobs })

const dragged = ref<{ job: string } | null>(null)
const over = ref('')
const planning = ref(false)
// Something changed since the routes were made: a driver is off, or a stop will be late.
const off = computed(() => !past.value && !!data.value?.routes.some((r) => r.date === day.value && ['PLANNED', 'RUNNING'].includes(r.state) && (r.warnings.length > 0 || r.stops.some((s) => s.warnings.length > 0))))
async function drop(driver: string) {
  const held = dragged.value
  dragged.value = null
  over.value = ''
  if (!held || past.value) return
  const jobs = ticked.value.includes(held.job) ? ticked.value : [held.job]
  if (await attempt(() => post('/api/delivery/assign', { driver, date: day.value, jobs, handed: false }), 'Given to the driver')) ticked.value = []
  await refresh()
}
function drag(job: string, event: DragEvent) {
  dragged.value = { job }
  event.dataTransfer!.effectAllowed = 'move'
  // Firefox does not drag anything without this.
  event.dataTransfer!.setData('text/plain', job)
}
async function act(id: string, action: string, done: string) {
  await attempt(() => post(`/api/records/delivery.job/${id}/actions/${action}`), done)
  await refresh()
}
</script>

<template>
  <PageHeader title="Dispatch board" :note="[day === today() ? `Today, ${formatDate(day)}` : formatDate(day), room].filter(Boolean).join('. ')">
    <UButton v-if="can('delivery.job.view')" to="/delivery/exceptions" color="neutral" variant="outline" icon="i-lucide-list-checks">Exceptions</UButton>
    <UButton v-if="data && !past && data.drivers.length" color="neutral" variant="outline" icon="i-lucide-route" @click="planning = true">{{ off ? 'Plan again' : 'Plan the day' }}</UButton>
    <UButton v-if="can('delivery.job.create')" icon="i-lucide-plus" :to="newWith('delivery.job', { date: day })">New job</UButton>
  </PageHeader>
  <div class="mb-4 flex flex-wrap items-center gap-2">
    <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Day before" @click="step(-1)" />
    <UButton color="neutral" variant="outline" :disabled="day === today()" @click="go(undefined)">Today</UButton>
    <UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Day after" @click="step(1)" />
    <input class="input w-38" type="date" aria-label="Day" :value="day" @change="($event.target as HTMLInputElement).value && go(($event.target as HTMLInputElement).value)" />
  </div>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-[36rem] rounded-xl" aria-label="Loading" />
  <template v-else>
    <p v-for="a in full" :key="a.id" class="panel mb-3 flex items-center gap-2 p-3 text-sm"><UIcon name="i-lucide-triangle-alert" class="size-4 shrink-0 text-warning" />{{ a.name }} is full: {{ count(a.jobs, 'job') }} for {{ a.capacity }} places.</p>
    <div class="mb-3 flex border-b border-line xl:hidden" role="tablist" aria-label="Part of the board"><button v-for="[key, title] in tabs" :key="key" type="button" role="tab" :aria-selected="tab === key" class="-mb-px min-h-11 flex-1 border-b-2 text-sm" :class="tab === key ? 'border-brand font-medium text-brand' : 'border-transparent text-quiet'" @click="tab = key">{{ title }}</button></div>
    <div class="grid items-start gap-4 xl:grid-cols-[22rem_minmax(0,1fr)]">
      <section class="panel xl:sticky xl:top-18" :class="tab !== 'plan' && 'max-xl:hidden'" aria-label="To plan">
        <div class="space-y-2 border-b border-line p-3">
          <h2 class="font-semibold max-xl:hidden">To plan <span class="font-normal text-quiet">{{ data.waiting.length }}</span></h2>
          <div class="flex gap-2"><input v-model="search" class="input min-w-0 flex-1" type="search" placeholder="Search" aria-label="Search jobs" /><select v-if="areas.length > 1" v-model="area" class="input w-32" aria-label="Area"><option value="">All areas</option><option v-for="[id, name] in areas" :key="id" :value="id">{{ name }}</option></select></div>
          <div v-if="!past" class="flex flex-wrap items-center gap-2"><UButton size="sm" icon="i-lucide-user-round-check" :disabled="!chosen.length" @click="give(chosen)">Give {{ chosen.length || '' }} to a driver</UButton><UButton v-if="listed.length > 1" size="sm" color="neutral" variant="ghost" @click="ticked = ticked.length ? [] : listed.map((w) => w.id)">{{ ticked.length ? 'Choose none' : 'Choose all' }}</UButton></div>
        </div>
        <p v-if="!listed.length" class="p-6 text-center text-sm text-quiet">{{ data.waiting.length ? 'Nothing found.' : 'Everything has a driver.' }}</p>
        <ul class="max-h-[70vh] divide-y divide-line overflow-y-auto">
          <li v-for="w in jobsShown" :key="w.id" class="flex gap-3 p-3 text-sm" :class="[!past && 'xl:cursor-grab', dragged?.job === w.id && 'opacity-50']" :draggable="!past" @dragstart="drag(w.id, $event)" @dragend="dragged = null">
            <input v-if="!past" v-model="ticked" type="checkbox" class="mt-0.5" :value="w.id" :aria-label="`Choose ${w.recipient}`" />
            <div class="min-w-0 flex-1">
              <div class="flex items-start justify-between gap-2"><RouterLink :to="`/r/delivery.job/${w.id}`" class="min-w-0 truncate font-medium hover:underline">{{ w.recipient }}</RouterLink><span class="shrink-0 text-xs text-quiet">{{ w.number }}</span></div>
              <p class="truncate text-quiet" :title="w.address">{{ w.address }}</p>
              <p class="mt-1 flex flex-wrap items-center gap-x-2 gap-y-1 text-xs text-quiet">
                <span v-if="w.kind !== 'DELIVER'" class="font-medium text-ink">{{ kinds[w.kind] }}</span><span v-if="w.areaName">{{ w.areaName }}</span><span v-if="w.window">{{ w.window }}</span><span>{{ count(w.parcels, 'parcel') }}{{ w.weight ? `, ${formatNumber(w.weight)} kg` : '' }}</span><span v-if="Number(w.cashDue)">cash {{ formatMoney(w.cashDue) }}</span>
                <UBadge v-if="w.late" size="sm" color="error" variant="subtle" class="rounded-full">{{ w.date < data.today ? `Late, for ${formatDate(w.date)}` : 'Late' }}</UBadge><UBadge v-if="w.holder" size="sm" color="warning" variant="subtle" class="rounded-full">With {{ w.holder }}</UBadge>
              </p>
              <div v-if="w.state === 'FAILED'" class="mt-1.5">
                <p class="text-bad">{{ w.failedBecause }}</p>
                <div v-if="can('delivery.job.edit')" class="mt-1.5 flex flex-wrap gap-1.5">
                  <UButton v-if="w.holder" size="xs" color="neutral" variant="outline" @click="act(w.id, 'back', 'The parcel is at the depot')">It is back at the depot</UButton>
                  <template v-else><UButton size="xs" color="neutral" :variant="w.advice === 'RETURN' ? 'ghost' : 'outline'" @click="act(w.id, 'again', 'It will be tried again')">Try again</UButton><UButton size="xs" color="neutral" :variant="w.advice === 'RETURN' ? 'outline' : 'ghost'" @click="act(w.id, 'return', 'Given back to the sender')">Give back</UButton></template>
                </div>
              </div>
            </div>
          </li>
        </ul>
        <ShowMore :left="jobsLeft" @more="moreJobs" />
      </section>
      <div class="min-w-0 space-y-4">
        <RouteMap :class="tab !== 'map' && 'max-xl:hidden'" :depot="data.depot" :routes="data.routes" :waiting="data.waiting" :here="data.here" @job="openJob" />
        <div class="grid items-start gap-4 lg:grid-cols-2" :class="tab !== 'routes' && 'max-xl:hidden'">
          <RouteCard
            v-for="r in data.routes" :key="r.id" :route="r" :class="over === r.driver && 'ring-2 ring-brand'" @dragover.prevent="over = r.driver" @dragleave="over = ''" @drop.prevent="drop(r.driver)"
            @move="(s) => (giving = { jobs: [{ id: s.job, number: s.number, recipient: s.recipient }], out: r.state === 'RUNNING' })" @off="(s) => (takingOff = { stop: s, out: r.state === 'RUNNING' })"
          />
          <section v-for="d in idle" :key="d.id" class="panel border-dashed p-4 text-sm" :class="over === d.id && 'ring-2 ring-brand'" :aria-label="d.name" @dragover.prevent="over = d.id" @dragleave="over = ''" @drop.prevent="drop(d.id)">
            <h3 class="font-semibold">{{ d.name }}</h3><p class="text-quiet">{{ [d.vehicle ?? 'No vehicle', d.hours].filter(Boolean).join(' · ') }}</p><p class="mt-2 text-quiet">Nothing planned.<span v-if="!past" class="hidden xl:inline"> Drag a job here.</span></p>
          </section>
          <section v-if="!data.drivers.length" class="panel p-6 text-sm"><h3 class="font-semibold">There are no drivers yet</h3><p class="mt-1 text-quiet">Add the people who drive, and choose who signs in as whom.</p><UButton v-if="can('delivery.driver.create')" class="mt-3" to="/r/delivery.driver/new">Add a driver</UButton></section>
        </div>
      </div>
    </div>
  </template>
  <DayPlanDialog v-if="planning && data" :board="data" :date="day" @close="planning = false" />
  <AssignDialog v-if="giving" :jobs="giving.jobs" :out="giving.out" :date="past ? data!.today : day" @done="ticked = []" @close="giving = null" />
  <TakeOffDialog v-if="takingOff" v-bind="takingOff" @close="takingOff = null" />
</template>

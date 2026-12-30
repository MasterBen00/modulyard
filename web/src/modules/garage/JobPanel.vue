<script setup lang="ts">
import { computed, ref } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoment } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'
import Laters from './Laters.vue'
import SlotDialog from './SlotDialog.vue'
import TyreList from './TyreList.vue'
import { CHECKS, type OfJob, type Plan } from './kit'
import { copy, useSide } from './side'

/** What the workshop adds to the repair of a car: its lift, its check, what was put off, and a car to drive meanwhile. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const { data: j, refresh } = useSide<OfJob>('garage.job', props.record.id, `/api/garage/jobs/${props.record.id}`)
const router = useRouter()
const planning = ref<InstanceType<typeof SlotDialog>['$props']['entry'] | null>(null)
const { data: plan } = useQuery({ queryKey: ['garage', 'plan', 'now'], queryFn: () => get<Plan>('/api/garage/plan'), enabled: computed(() => !!planning.value) })
const car = computed(() => props.record.labels.deviceId ?? '')
const entry = (s?: OfJob['slots'][number]) => ({ id: s?.id ?? null, job: props.record.id, number: String(props.record.values.number), car: car.value, bay: s?.bay ?? '', startsAt: s?.startsAt ?? (props.record.values.comesAt as string | null) ?? null, minutes: s ? Math.round((Date.parse(s.endsAt) - Date.parse(s.startsAt)) / 60_000) : j.value!.minutes, person: s?.person ?? null, waits: s?.waits ?? false, note: s?.note ?? null })
const check = () => attempt(async () => { const { id } = await post<{ id: string }>('/api/garage/checks', { job: props.record.id }); await router.push(`/garage/check/${id}`) })
</script>

<template>
  <section v-if="j?.car" class="panel space-y-4 p-4 text-sm" aria-label="Car workshop">
    <div class="flex items-baseline justify-between gap-3"><h2 class="font-semibold">Car workshop</h2><RouterLink v-if="j.vehicle" :to="`/r/garage.vehicle/${j.vehicle}`" class="link">Car file</RouterLink></div>
    <div><h3 class="font-medium">On the lift</h3><p v-if="!j.slots.length" class="text-quiet">Not planned yet.</p><ul v-else><li v-for="s in j.slots" :key="s.id" class="flex justify-between gap-3 py-1"><span>{{ formatMoment(s.startsAt) }}<span v-if="s.waits" class="text-warning">, waits here</span></span><button v-if="j.canPlan" type="button" class="link" @click="planning = entry(s)">Change</button></li></ul><UButton v-if="j.canPlan && (j.open || j.booked)" size="sm" color="neutral" variant="outline" class="mt-2" @click="planning = entry()">Plan a time</UButton></div>
    <div class="border-t border-line pt-3"><h3 class="font-medium">Check</h3><ul v-if="j.checks.length"><li v-for="c in j.checks" :key="c.id" class="flex justify-between gap-3 py-1"><RouterLink :to="`/garage/check/${c.id}`" class="link">{{ c.number }}</RouterLink><span class="text-right" :class="c.state === 'SENT' ? 'text-warning' : 'text-quiet'">{{ CHECKS[c.state] }}<span class="block">{{ c.red }} now, {{ c.amber }} soon</span></span></li></ul><UButton v-if="j.canFloor && j.open && !j.checks.some((c) => c.state === 'OPEN')" size="sm" class="mt-2" icon="i-lucide-clipboard-check" @click="check">{{ j.checks.length ? 'Check again' : 'Check the car' }}</UButton></div>
    <div v-if="j.later.length" class="border-t border-line pt-3"><h3 class="font-medium">Put off at the last visits</h3><Laters :later="j.later" /></div>
    <div v-if="j.tyres.length" class="border-t border-line pt-3"><h3 class="font-medium">Tyres</h3><TyreList :tyres="j.tyres" /></div>
    <div v-if="can('garage.drive.view')" class="border-t border-line pt-3"><h3 class="font-medium">Our car</h3><ul v-if="j.drives.length"><li v-for="d in j.drives" :key="d.id" class="py-1"><RouterLink :to="`/r/garage.drive/${d.id}`" class="link">{{ d.car }}</RouterLink><span class="text-quiet">, until {{ formatMoment(d.until) }}</span></li></ul><p v-else class="text-quiet">None. <RouterLink v-if="can('garage.drive.create') && (j.open || j.booked)" :to="newWith('garage.drive', { jobId: record.id }, { jobId: String(record.values.number) })" class="link">Promise one</RouterLink></p></div>
    <p v-if="j.page" class="border-t border-line pt-3"><button type="button" class="link" @click="copy(j.page)">Copy the link to the owner's page of this car</button></p>
    <SlotDialog v-if="planning && plan" :entry="planning" :bays="plan.bays" :people="plan.people" @close="planning = null" @done="planning = null; refresh()" />
  </section>
</template>

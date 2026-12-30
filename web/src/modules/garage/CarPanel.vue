<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import { formatDate, formatNumber, today } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt } from '../../core/ui/toast'
import Laters from './Laters.vue'
import TyreList from './TyreList.vue'
import { JOBS, type DateLine, type Later, type TyreSet, type Visit } from './kit'
import { copy, useSide } from './side'

/** What is due for this car, what was put off, its tyres and its visits. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface View { device: string; car: string; plate: string | null; meter: number | null; distanceUnit: string; page: string | null; dates: DateLine[]; visits: Visit[]; later: Later[]; tyres: TyreSet[] }
const path = `/api/garage/cars/${props.record.id}`
const { data: c, refresh } = useSide<View>('garage.vehicle', props.record.id, path)
const doing = ref<DateLine | null>(null)
const v = ref({ on: '', meter: '' })
const form = useForm()
function begin(d: DateLine) { doing.value = d; v.value = { on: today(), meter: c.value?.meter ? String(c.value.meter) : '' } }
async function done() { if (await form.submit(() => post(`${path}/dates/${doing.value!.id}`, { on: v.value.on || null, meter: Number(v.value.meter) || null }))) { doing.value = null; await refresh() } }
const asking = ref(false)
async function fresh() { asking.value = false; await attempt(() => post(`${path}/new-page`), 'The old link does not work any more'); await refresh() }
</script>

<template>
  <template v-if="c">
    <section class="panel space-y-3 p-4 text-sm" aria-label="Due"><h2 class="font-semibold">Due</h2><p v-if="!c.dates.length" class="text-quiet">Add the safety inspection and other days under "Edit". We remind the owner in time.</p>
      <ul v-else class="divide-y divide-line"><li v-for="d in c.dates" :key="d.id" class="flex items-start justify-between gap-3 py-2"><span class="min-w-0"><span class="font-medium break-words">{{ d.text }}</span><span class="block" :class="d.late ? 'text-bad' : d.soon ? 'text-warning' : 'text-quiet'">{{ [d.onDate && formatDate(d.onDate), d.atMeter && `at ${formatNumber(d.atMeter)} ${c.distanceUnit.toLowerCase()}`].filter(Boolean).join(', ') }}{{ d.late ? ', late' : '' }}</span></span><button v-if="can('garage.vehicle.edit')" type="button" class="link shrink-0" @click="begin(d)">Done</button></li></ul>
      <p v-if="c.page" class="flex flex-wrap gap-x-4 gap-y-1 border-t border-line pt-3"><a :href="c.page" target="_blank" rel="noopener" class="link">Page for the owner</a><button type="button" class="link" @click="copy(c.page)">Copy the link</button><button type="button" class="link" @click="asking = true">Make a new link</button></p></section>
    <section v-if="c.later.length" class="panel p-4 text-sm" aria-label="Put off"><h2 class="font-semibold">Put off</h2><Laters :later="c.later" /></section>
    <section class="panel p-4 text-sm" aria-label="Tyres"><div class="flex items-baseline justify-between gap-3"><h2 class="font-semibold">Tyres</h2><RouterLink v-if="can('garage.tyres.create')" :to="newWith('garage.tyres', { deviceId: c.device }, { deviceId: c.car })" class="link">Add a set</RouterLink></div><p v-if="!c.tyres.length" class="mt-1 text-quiet">We keep none.</p><TyreList v-else :tyres="c.tyres" /></section>
    <section v-if="can('repairs.job.view')" class="panel p-4 text-sm" aria-label="Visits"><h2 class="font-semibold">Visits</h2><p v-if="!c.visits.length" class="mt-1 text-quiet">None yet.</p><ul v-else class="divide-y divide-line"><li v-for="x in c.visits" :key="x.id" class="py-2"><p class="flex justify-between gap-3"><RouterLink :to="`/r/repairs.job/${x.id}`" class="link">{{ x.number }}</RouterLink><span class="text-quiet">{{ JOBS[x.state] }}</span></p><p class="break-words">{{ x.problem }}</p><p class="text-quiet">{{ formatDate(x.at.slice(0, 10)) }}{{ x.meter ? `, ${formatNumber(x.meter)} ${c.distanceUnit.toLowerCase()}` : '' }}</p></li></ul></section>
    <ModalDialog v-if="doing" :title="`${doing.text}: done`" @close="doing = null"><form class="space-y-4 text-sm" novalidate @submit.prevent="done"><TextField v-model="v.on" type="date" label="Done on" /><TextField v-model="v.meter" :label="`Meter, ${c.distanceUnit.toLowerCase()}`" inputmode="numeric" /><p class="text-quiet">When it comes again and again, the next day is set from this one.</p><p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Save</UButton></div></form></ModalDialog>
    <ModalDialog v-if="asking" title="Make a new link?" @close="asking = false"><div class="space-y-4 text-sm"><p>Do this when the car was sold, or the link went to somebody else. The old link stops working at once.</p><div class="flex justify-end"><UButton @click="fresh">Make a new link</UButton></div></div></ModalDialog>
  </template>
</template>

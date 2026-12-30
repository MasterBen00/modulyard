<script setup lang="ts">
import { computed, ref } from 'vue'
import { formatDate, formatNumber } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import BirthDialog from './BirthDialog.vue'
import EventDialog from './EventDialog.vue'
import EventList from './EventList.vue'
import LeaveDialog from './LeaveDialog.vue'
import MoveDialog from './MoveDialog.vue'
import TreatedList from './TreatedList.vue'
import { GONE, type Beast, type Event, type Named, type Treated } from './kit'
import { useSide } from './side'

/** One animal: how it does, its family, its medicines and what happened. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface View { state: string; sex: string; herdId: string | null; herd: string | null; species: string | null; weightUnit: string; weight: string | null; gain: string | null; bredOn: string | null; bredWith: string | null; pregnant: boolean; dueOn: string | null; milkFrom: string | null; meatFrom: string | null; waitReason: string | null; mother: Named | null; father: Named | null; young: Beast[]; events: Event[]; treatments: Treated[]; groups: Named[]; canCare: boolean }
const path = `/api/farm/animals/${props.record.id}`
const { data: a, refresh } = useSide<View>('farm.animal', props.record.id, path)
const open = ref<'event' | 'birth' | 'leave' | 'move' | null>(null)
async function done() { open.value = null; await refresh() }
const name = computed(() => [props.record.values.tag, props.record.values.name].filter(Boolean).join(' '))
const here = computed(() => a.value !== undefined && !(a.value.state in GONE))
</script>

<template>
  <template v-if="a">
    <section class="panel space-y-3 p-4 text-sm" aria-label="Now"><p v-if="!here" class="text-base font-semibold">{{ GONE[a.state] }}</p>
      <p v-if="here && (a.milkFrom || a.meatFrom)" class="rounded bg-warning/15 p-3">{{ [a.milkFrom && `Throw milk and eggs away until ${formatDate(a.milkFrom)}.`, a.meatFrom && `No meat until ${formatDate(a.meatFrom)}.`, a.waitReason].filter(Boolean).join(' ') }}</p>
      <p v-if="a.herd"><RouterLink :to="`/r/farm.herd/${a.herdId}`" class="link">{{ a.herd }}</RouterLink></p><p v-if="a.weight">{{ formatNumber(a.weight) }} {{ a.weightUnit }}<span v-if="a.gain" class="text-quiet">, {{ formatNumber(a.gain, 2) }} {{ a.weightUnit }} a day since the time before</span></p>
      <p v-if="here && a.dueOn">{{ a.pregnant ? 'Carries young. Birth' : 'Mated. If it carries young, birth' }} around {{ formatDate(a.dueOn) }}<span v-if="a.bredWith" class="text-quiet">, with {{ a.bredWith }}</span></p>
      <div v-if="a.canCare && here && !record.archived" class="flex flex-wrap gap-2"><UButton @click="open = 'event'">Write down</UButton><UButton v-if="a.sex === 'FEMALE'" color="neutral" variant="outline" @click="open = 'birth'">Birth</UButton><UButton v-if="can('farm.treatment.create')" color="neutral" variant="outline" :to="newWith('farm.treatment', { animalId: record.id }, { animalId: name })">Give medicine</UButton><UButton color="neutral" variant="outline" @click="open = 'move'">Move</UButton><UButton color="neutral" variant="outline" @click="open = 'leave'">It leaves</UButton></div></section>
    <section v-if="a.mother || a.father || a.young.length" class="panel p-4 text-sm" aria-label="Family"><h2 class="font-semibold">Family</h2><p v-if="a.mother" class="mt-1">Mother: <RouterLink :to="`/r/farm.animal/${a.mother.id}`" class="link">{{ a.mother.name }}</RouterLink></p><p v-if="a.father" class="mt-1">Father: <RouterLink :to="`/r/farm.animal/${a.father.id}`" class="link">{{ a.father.name }}</RouterLink></p><ul v-if="a.young.length" class="mt-1 divide-y divide-line"><li v-for="y in a.young" :key="y.id" class="flex justify-between gap-3 py-1.5"><RouterLink :to="`/r/farm.animal/${y.id}`" class="link">{{ [y.tag, y.name].filter(Boolean).join(' ') }}</RouterLink><span v-if="y.on" class="text-quiet">born {{ formatDate(y.on) }}</span></li></ul></section>
    <section v-if="a.treatments.length" class="panel p-4 text-sm" aria-label="Medicines"><h2 class="font-semibold">Medicines</h2><TreatedList :treatments="a.treatments" /></section>
    <section class="panel p-4 text-sm" aria-label="What happened"><h2 class="font-semibold">What happened</h2><p v-if="!a.events.length" class="mt-1 text-quiet">Nothing yet.</p><EventList v-else own :events="a.events" :unit="a.weightUnit" /></section>
    <EventDialog v-if="open === 'event'" :path="`${path}/events`" :title="name" :kinds="a.sex === 'FEMALE' ? ['WEIGHT', 'BRED', 'PREGNANT', 'EMPTY', 'NOTE'] : ['WEIGHT', 'NOTE']" :unit="a.weightUnit" @close="open = null" @done="done" />
    <BirthDialog v-if="open === 'birth'" :animal="record.id" :title="name" @close="open = null" @done="done" />
    <LeaveDialog v-if="open === 'leave'" :path="`${path}/leave`" :title="`${name} leaves`" :counted="false" @close="open = null" @done="done" />
    <MoveDialog v-if="open === 'move'" :animals="[{ id: record.id, name }]" chosen @close="open = null" @done="done" />
  </template>
</template>

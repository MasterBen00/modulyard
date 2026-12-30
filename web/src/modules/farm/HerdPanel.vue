<script setup lang="ts">
import { computed, ref } from 'vue'
import { formatDate, formatMoney, formatNumber } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import EventDialog from './EventDialog.vue'
import EventList from './EventList.vue'
import GatherDialog from './GatherDialog.vue'
import LeaveDialog from './LeaveDialog.vue'
import MoveDialog from './MoveDialog.vue'
import TaskList from './TaskList.vue'
import TreatedList from './TreatedList.vue'
import WorkDialog from './WorkDialog.vue'
import { many, type Beast, type Event, type Group, type Task, type Treated } from './kit'
import { useSide } from './side'

/** A group of animals: what it gave, what it eats, who is in it, and what happened. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface View { group: Group; weightUnit: string; animals: Beast[]; days: { day: string; quantity: string; thrown: string }[]; events: Event[]; tasks: Task[]; treatments: Treated[]; feed: string | null; feedName: string | null; feedDay: string | null; feedUnit: string | null; cost: string | null; worth: string | null; canWork: boolean; canCare: boolean; canMoney: boolean }
const path = `/api/farm/herds/${props.record.id}`
const { data: h, refresh } = useSide<View>('farm.herd', props.record.id, path)
const open = ref<'gather' | 'feed' | 'work' | 'change' | 'leave' | 'move' | null>(null)
const doing = ref<Task | null>(null)
async function done() { open.value = null; doing.value = null; await refresh() }
const top = computed(() => Math.max(1, ...(h.value?.days ?? []).map((d) => Number(d.quantity) + Number(d.thrown))))
const name = computed(() => String(props.record.values.name))
const all = ref(false)
</script>

<template>
  <template v-if="h">
    <section class="panel space-y-3 p-4 text-sm" aria-label="Now"><p class="text-base font-semibold">{{ many(h.group.heads, 'animal') }}<span v-if="h.group.most" class="font-normal text-quiet">, room for {{ h.group.most }}</span></p>
      <p v-if="h.group.milkFrom || h.group.meatFrom" class="rounded bg-warning/15 p-3">{{ [h.group.milkFrom && `Throw milk and eggs away until ${formatDate(h.group.milkFrom)}.`, h.group.meatFrom && `No meat until ${formatDate(h.group.meatFrom)}.`, h.group.waitReason].filter(Boolean).join(' ') }}</p><p v-else-if="h.group.apart.length" class="rounded bg-warning/15 p-3">Keep apart: {{ h.group.apart.join(', ') }}</p>
      <p v-if="h.feedName && h.feedDay">Eats {{ formatNumber(h.feedDay) }} {{ h.feedUnit }} {{ h.feedName }} a day</p>
      <div v-if="!record.archived" class="flex flex-wrap gap-2"><UButton v-if="h.canCare && h.group.item" icon="i-lucide-plus" @click="open = 'gather'">Add {{ h.group.itemName?.toLowerCase() }}</UButton><UButton v-if="h.canWork && h.feed" color="neutral" variant="outline" @click="open = 'feed'">Feed</UButton><UButton v-if="h.canWork" color="neutral" variant="outline" @click="open = 'work'">Write down work</UButton><UButton v-if="can('farm.treatment.create')" color="neutral" variant="outline" :to="newWith('farm.treatment', { herdId: record.id }, { herdId: name })">Give medicine</UButton><template v-if="h.canCare && !h.group.each"><UButton color="neutral" variant="outline" @click="open = 'change'">Count</UButton><UButton color="neutral" variant="outline" @click="open = 'leave'">Some left</UButton></template></div></section>
    <section v-if="h.group.item && h.days.some((d) => Number(d.quantity) || Number(d.thrown))" class="panel p-4 text-sm" :aria-label="h.group.itemName ?? 'What it gave'"><h2 class="font-semibold">{{ h.group.itemName ?? 'What it gave' }}</h2><ul class="mt-2 space-y-1"><li v-for="d in h.days" :key="d.day" class="grid grid-cols-[5.5rem_1fr_auto] items-center gap-2"><span class="text-quiet">{{ formatDate(d.day) }}</span><span class="flex h-3 overflow-hidden rounded-sm" aria-hidden="true"><span class="bg-brand" :style="{ width: `${Number(d.quantity) / top * 100}%` }" /><span class="bg-(--ui-error)" :style="{ width: `${Number(d.thrown) / top * 100}%` }" /></span><span class="tabular-nums">{{ formatNumber(d.quantity) }}<span v-if="Number(d.thrown)" class="text-bad">, {{ formatNumber(d.thrown) }} thrown away</span></span></li></ul></section>
    <section v-if="h.group.each" class="panel p-4 text-sm" aria-label="Animals"><div class="flex items-baseline justify-between gap-3"><h2 class="font-semibold">Animals</h2><span class="flex gap-3"><button v-if="h.canCare && h.animals.length" type="button" class="link" @click="open = 'move'">Move</button><RouterLink v-if="can('farm.animal.create')" :to="newWith('farm.animal', { herdId: record.id }, { herdId: name })" class="link">Add one</RouterLink></span></div><p v-if="!h.animals.length" class="mt-1 text-quiet">None yet.</p><ul v-else class="divide-y divide-line"><li v-for="a in all ? h.animals : h.animals.slice(0, 10)" :key="a.id" class="py-2"><RouterLink :to="`/r/farm.animal/${a.id}`" class="link">{{ [a.tag, a.name].filter(Boolean).join(' ') }}</RouterLink><span v-if="a.text" class="block text-quiet">{{ a.text }}</span></li></ul><button v-if="h.animals.length > 10 && !all" type="button" class="link" @click="all = true">Show all {{ h.animals.length }}</button></section>
    <section v-if="h.treatments.length" class="panel p-4 text-sm" aria-label="Medicines"><h2 class="font-semibold">Medicines</h2><TreatedList :treatments="h.treatments" /></section>
    <section v-if="h.tasks.length" class="panel p-4 text-sm" aria-label="Diary"><h2 class="font-semibold">Diary</h2><TaskList :tasks="h.tasks" :can-work="h.canWork" @done="doing = $event" /></section>
    <section v-if="h.events.length" class="panel p-4 text-sm" aria-label="What happened"><h2 class="font-semibold">What happened</h2><EventList :events="h.events" :unit="h.weightUnit" /></section>
    <section v-if="h.canMoney && h.cost !== null" class="panel p-4 text-sm" aria-label="Cost"><h2 class="font-semibold">Last 12 months</h2><p class="mt-1 flex justify-between gap-3">Feed, medicine and work<b class="tabular-nums">{{ formatMoney(h.cost) }}</b></p><p v-if="h.worth !== null" class="flex justify-between gap-3">Went into the stock<b class="tabular-nums">{{ formatMoney(h.worth) }}</b></p></section>
    <GatherDialog v-if="open === 'gather'" :group="h.group" @close="open = null" @done="done" />
    <WorkDialog v-if="open === 'feed'" :herd="record.id" :place="name" kind="FEED" name="Feed" :goods="h.feed ? [{ item: h.feed, name: h.feedName ?? '', quantity: h.feedDay ?? '', unit: h.feedUnit ?? '' }] : []" @close="open = null" @done="done" />
    <WorkDialog v-if="open === 'work'" :herd="record.id" :place="name" kind="CARE" @close="open = null" @done="done" />
    <WorkDialog v-if="doing" :task="doing" @close="doing = null" @done="done" />
    <EventDialog v-if="open === 'change'" :path="`${path}/change`" :title="name" :kinds="['COUNT', 'CAME']" @close="open = null" @done="done" />
    <LeaveDialog v-if="open === 'leave'" :path="`${path}/leave`" :title="`${name}: some left`" counted @close="open = null" @done="done" />
    <MoveDialog v-if="open === 'move'" :animals="h.animals.map((a) => ({ id: a.id, name: [a.tag, a.name].filter(Boolean).join(' ') }))" @close="open = null" @done="done" />
  </template>
</template>

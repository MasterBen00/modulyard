<script setup lang="ts">
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatDate, formatMoney, formatNumber, today } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import HarvestDialog from './HarvestDialog.vue'
import TaskList from './TaskList.vue'
import WorkDialog from './WorkDialog.vue'
import { part, type Bar, type Task } from './kit'
import { copy, useSide } from './side'

/** A planting from sowing to the last harvest: what comes next, its diary, what came in and what it cost. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface View { bar: Bar | null; areaUnit: string; rotation: string | null; tasks: Task[]; harvests: { id: string; number: string; day: string; quantity: string; lost: string; grade: string | null; page: string | null }[]; costs: { day: string; kind: string; text: string; item: string | null; quantity: string | null; unit: string | null; lot: string | null; amount: string }[]; total: string | null; each: string | null; canWork: boolean; canReap: boolean; canMoney: boolean }
const path = `/api/farm/plantings/${props.record.id}`
const { data: p, refresh } = useSide<View>('farm.planting', props.record.id, path)
const open = computed(() => ['GROWING', 'HARVEST'].includes(p.value?.bar?.state ?? ''))
const waits = computed(() => { const f = p.value?.bar?.harvestFrom; return f && f > today() ? f : null })
const asking = ref<'sow' | 'finish' | 'harvest' | 'work' | null>(null)
const doing = ref<Task | null>(null)
const form = useForm()
const v = ref({ day: today(), state: 'DONE', why: '' })
function ask(what: 'sow' | 'finish') { v.value = { day: today(), state: Number(p.value?.bar?.harvested) > 0 ? 'DONE' : 'FAILED', why: '' }; asking.value = what }
async function done() { asking.value = null; doing.value = null; await refresh() }
async function send() {
  const sow = asking.value === 'sow'
  if (!(await form.submit(() => post(`${path}/${sow ? 'sow' : 'finish'}`, sow ? { day: v.value.day || null } : { ...v.value, day: v.value.day || null, why: v.value.why.trim() || null })))) return
  toast(sow ? 'It grows. The work ahead moved with it' : 'Finished')
  await done()
}
const all = ref(false)
</script>

<template>
  <template v-if="p">
    <section v-if="p.bar" class="panel space-y-3 p-4 text-sm" aria-label="Growing">
      <p v-if="p.rotation" class="rounded bg-warning/15 p-3">{{ p.rotation }}</p>
      <template v-if="p.bar.state === 'PLANNED'"><p>Sow it on {{ formatDate(p.bar.from) }}.</p><UButton v-if="p.canReap" icon="i-lucide-sprout" @click="ask('sow')">It is sown</UButton></template>
      <template v-else><div v-if="part(p.bar.harvested, p.bar.expected) !== null"><p class="flex justify-between gap-3"><span>{{ formatNumber(p.bar.harvested) }} of {{ formatNumber(p.bar.expected) }} {{ p.bar.unit }}</span><span>{{ part(p.bar.harvested, p.bar.expected) }}%</span></p><div class="mt-1 h-2 overflow-hidden rounded-full bg-line" aria-hidden="true"><div class="h-full bg-(--ui-success)" :style="{ width: `${part(p.bar.harvested, p.bar.expected)}%` }" /></div></div><p v-else>{{ formatNumber(p.bar.harvested) }} {{ p.bar.unit }} harvested</p>
        <p v-if="waits && open" class="rounded bg-warning/15 p-3">Do not harvest before {{ formatDate(waits) }}. {{ p.bar.waitReason }}</p>
        <div v-if="open" class="flex flex-wrap gap-2"><UButton v-if="p.canReap && !waits" icon="i-lucide-wheat" @click="asking = 'harvest'">Harvest</UButton><UButton v-if="p.canWork" color="neutral" variant="outline" icon="i-lucide-notebook-pen" @click="asking = 'work'">Write down work</UButton><UButton v-if="p.canReap" color="neutral" variant="ghost" @click="ask('finish')">Finish it</UButton></div></template>
    </section>
    <section v-if="p.harvests.length" class="panel p-4 text-sm" aria-label="Harvests"><h2 class="font-semibold">Harvests</h2><ul class="divide-y divide-line"><li v-for="h in p.harvests" :key="h.id" class="py-2"><p class="flex justify-between gap-3"><RouterLink :to="`/r/farm.harvest/${h.id}`" class="link">{{ h.number }}</RouterLink><b class="tabular-nums">{{ formatNumber(h.quantity) }} {{ p.bar?.unit }}</b></p><p class="text-quiet">{{ [formatDate(h.day), h.grade].filter(Boolean).join(', ') }}</p><button v-if="h.page" type="button" class="link" @click="copy(h.page)">Copy the link for buyers</button></li></ul></section>
    <section class="panel p-4 text-sm" aria-label="Diary"><h2 class="font-semibold">Diary</h2><p v-if="!p.tasks.length" class="mt-1 text-quiet">Nothing is planned or written down.</p><TaskList v-else :tasks="p.tasks" :can-work="p.canWork && (open || p.bar?.state === 'PLANNED')" @done="doing = $event" /></section>
    <section v-if="p.canMoney" class="panel p-4 text-sm" aria-label="Cost"><h2 class="font-semibold">Cost</h2><p class="mt-1 flex justify-between gap-3">Until now<b class="tabular-nums">{{ formatMoney(p.total) }}</b></p><p v-if="p.each" class="flex justify-between gap-3">For one {{ p.bar?.unit }}<b class="tabular-nums">{{ formatMoney(p.each) }}</b></p>
      <template v-if="p.costs.length"><ul class="mt-2 divide-y divide-line border-t border-line"><li v-for="(c, i) in all ? p.costs : p.costs.slice(0, 6)" :key="i" class="flex justify-between gap-3 py-2"><span class="min-w-0 break-words">{{ c.item ?? c.text }}<span class="block text-quiet">{{ [formatDate(c.day), c.kind === 'WORK' ? `${formatNumber(c.quantity)} h` : c.quantity ? `${formatNumber(c.quantity)} ${c.unit}` : null, c.lot].filter(Boolean).join(', ') }}</span></span><span class="shrink-0 tabular-nums">{{ formatMoney(c.amount) }}</span></li></ul><button v-if="p.costs.length > 6 && !all" type="button" class="link" @click="all = true">Show all {{ p.costs.length }}</button></template></section>
    <HarvestDialog v-if="asking === 'harvest' && p.bar" :bar="p.bar" @close="asking = null" @done="done" />
    <WorkDialog v-if="asking === 'work'" :planting="record.id" :place="p.bar?.title" @close="asking = null" @done="done" />
    <WorkDialog v-if="doing" :task="doing" @close="doing = null" @done="done" />
    <ModalDialog v-if="asking === 'sow' || asking === 'finish'" :title="asking === 'sow' ? 'It is sown' : 'Finish this planting'" @close="asking = null"><form class="space-y-4 text-sm" novalidate @submit.prevent="send"><FormField v-if="asking === 'finish'" v-slot="x" label="How it ended" :error="form.fields.value.state"><select :id="x.id" v-model="v.state" class="input"><option value="DONE">All is harvested</option><option value="FAILED">The crop was lost</option></select></FormField><TextField v-model="v.day" type="date" :label="asking === 'sow' ? 'Sown on' : 'Finished on'" :error="form.fields.value.day" /><TextField v-if="asking === 'finish'" v-model="v.why" :label="v.state === 'FAILED' ? 'What happened' : 'Note'" maxlength="500" :error="form.fields.value.why" /><p v-if="asking === 'sow'" class="text-quiet">The work ahead and the day of the harvest move with this day.</p><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Save</UButton></div></form></ModalDialog>
  </template>
</template>

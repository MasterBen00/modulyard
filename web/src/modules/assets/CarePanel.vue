<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatMoney, formatNumber, today } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { priorities, workStates, type Care, type MeterView } from './kit'
import ReadingDialog from './ReadingDialog.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'care', props.record.version]), queryFn: () => get<Care>(`/api/assets/${props.record.id}/care`), placeholderData: (before) => before })
const reading = ref<MeterView | null>(null)
interface Condition { id: string; name: string; unit: string; state: 'NONE' | 'NORMAL' | 'LOW' | 'HIGH'; lastValue: string | null; lastAt: string | null; silent: boolean }
const { data: conditions } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'conditions']), enabled: can('assets.condition.view'), queryFn: () => get<Condition[]>(`/api/assets/${props.record.id}/conditions`) })
const live = computed(() => !props.record.archived && props.record.values.state !== 'DISPOSED')
const with_ = computed(() => [{ assetId: props.record.id }, { assetId: props.record.values.name as string }] as const)
</script>

<template>
  <section v-if="data" class="panel space-y-4 p-4 text-sm" aria-label="Care">
    <div>
      <h2 class="font-semibold">Care</h2>
      <p v-if="data.warrantyUntil" class="mt-1" :class="data.underWarranty ? 'text-ink' : 'text-quiet'">{{ data.underWarranty ? 'Under warranty until' : 'The warranty ended on' }} {{ formatDate(data.warrantyUntil) }}</p>
    </div>
    <div v-if="live" class="flex flex-wrap gap-2">
      <UButton v-if="can('assets.request.create')" color="neutral" variant="outline" icon="i-lucide-triangle-alert" :to="`/asset/report?asset=${record.id}`">Report a breakdown</UButton>
      <UButton v-if="can('assets.work_order.create')" color="neutral" variant="outline" icon="i-lucide-wrench" :to="newWith('assets.work_order', ...with_)">New work order</UButton>
      <UButton color="neutral" variant="outline" icon="i-lucide-qr-code" :to="`/asset/labels?asset=${record.id}`">Label</UButton>
    </div>
    <div v-if="data.open.length">
      <h3 class="font-medium">Open now</h3>
      <ul class="mt-1.5 space-y-2"><li v-for="w in data.open" :key="w.id" class="flex justify-between gap-3"><span class="min-w-0"><RouterLink :to="`/r/${w.type}/${w.id}`" class="link break-words">{{ w.title }}</RouterLink><span class="block text-quiet">{{ w.number }}, {{ workStates[w.state]?.toLowerCase() }}<template v-if="w.dueOn">, <span :class="w.dueOn < today() && 'text-bad'">due {{ formatDate(w.dueOn) }}</span></template></span></span><span class="shrink-0" :class="['HIGH', 'URGENT'].includes(w.priority) ? 'text-bad' : 'text-quiet'">{{ priorities[w.priority] }}</span></li></ul>
    </div>
    <div v-if="data.meters.length || (live && can('assets.meter.create'))">
      <h3 class="font-medium">Meters</h3>
      <ul class="mt-1.5 space-y-2"><li v-for="m in data.meters" :key="m.id" class="flex items-center justify-between gap-3"><span class="min-w-0"><span class="block break-words">{{ m.name }}</span><span class="text-quiet">{{ m.reading ? `${formatNumber(m.reading)} ${m.unit}, ${formatDate(m.readOn)}` : 'Not read yet' }}</span></span><UButton v-if="data.canRead" color="neutral" variant="outline" size="sm" :aria-label="`Read ${m.name}`" @click="reading = m">Read</UButton></li></ul>
      <RouterLink v-if="live && can('assets.meter.create')" :to="newWith('assets.meter', ...with_)" class="link mt-1.5 inline-block">Add a meter</RouterLink>
    </div>
    <div v-if="conditions?.length || (live && can('assets.condition.create'))">
      <h3 class="font-medium">Conditions</h3>
      <ul class="mt-1.5 space-y-2"><li v-for="c in conditions" :key="c.id" class="flex items-start justify-between gap-3"><span class="min-w-0"><RouterLink :to="`/r/assets.condition/${c.id}`" class="link break-words">{{ c.name }}</RouterLink><span v-if="c.silent" class="block text-bad">The sensor is silent</span></span><span class="shrink-0 text-right tabular-nums" :class="c.state === 'LOW' || c.state === 'HIGH' ? 'text-bad' : 'text-quiet'">{{ c.lastValue === null ? 'No value yet' : `${formatNumber(c.lastValue)} ${c.unit}` }}<span v-if="c.state === 'LOW' || c.state === 'HIGH'" class="block">{{ c.state === 'LOW' ? 'Too low' : 'Too high' }}</span></span></li></ul>
      <RouterLink v-if="live && can('assets.condition.create')" :to="newWith('assets.condition', ...with_)" class="link mt-1.5 inline-block">Add a condition</RouterLink>
    </div>
    <div v-if="data.plans.length || (live && data.canPlan)">
      <h3 class="font-medium">Planned maintenance</h3>
      <ul class="mt-1.5 space-y-2"><li v-for="p in data.plans" :key="p.id"><RouterLink :to="`/r/assets.plan/${p.id}`" class="link break-words">{{ p.name }}</RouterLink><span class="block" :class="p.late ? 'text-bad' : 'text-quiet'">{{ [p.nextOn && formatDate(p.nextOn), p.nextAt && `at ${formatNumber(p.nextAt)} ${p.unit}`].filter(Boolean).join(' or ') || 'Not set' }}<template v-if="p.order">, <RouterLink :to="`/r/assets.work_order/${p.orderId}`" class="link">{{ p.order }}</RouterLink></template></span></li></ul>
      <RouterLink v-if="live && data.canPlan" :to="newWith('assets.plan', ...with_)" class="link mt-1.5 inline-block">Add a plan</RouterLink>
    </div>
    <div v-if="data.done.length">
      <h3 class="font-medium">Done</h3>
      <ul class="mt-1.5 space-y-1.5"><li v-for="w in data.done" :key="w.id" class="flex justify-between gap-3"><span class="min-w-0"><RouterLink :to="`/r/${w.type}/${w.id}`" class="link break-words">{{ w.title }}</RouterLink><span class="block text-quiet">{{ formatDate(w.finishedOn) }}</span></span><span v-if="w.cost" class="shrink-0 tabular-nums">{{ formatMoney(w.cost) }}</span></li></ul>
    </div>
    <ReadingDialog v-if="reading" :meter="reading" @close="reading = null" />
  </section>
</template>

<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatMoney, formatNumber } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import OrderDocumentsPanel from '../accounting/OrderDocumentsPanel.vue'
import BillDialog from './BillDialog.vue'
import ClientPanel from './ClientPanel.vue'
import PrepaidPanel from './PrepaidPanel.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Figures { income: string; hoursCost: string; otherCosts: string; profit: string; margin: string | null; hours: string; waitingHours: string; noCostHours: string; budget: string | null; budgetUsed: string | null; budgetHours: string | null; toFinishHours: string | null; toFinish: string | null; expectedCost: string | null }
const { data } = useQuery({ queryKey: computed(() => ['list', 'project-money', props.record.id, props.record.version]), queryFn: () => get<Figures>(`/api/projects/${props.record.id}/money`), enabled: computed(() => can('projects.money.see')) })
const billing = ref(false)
const open = computed(() => !props.record.archived)
const project = computed(() => ({ values: { projectId: props.record.id }, labels: { projectId: props.record.values.name as string } }))
const label = computed(() => ({ id: props.record.values.costCentreId as string, name: props.record.labels.costCentreId ?? '' }))
const cash = computed(() => newWith('accounting.cash_entry', { direction: 'SPENT', costCentreId: label.value.id }, { costCentreId: label.value.name }))
const bill = computed(() => newWith('accounting.bill', { lines: [{ quantity: '1', costCentreId: label.value.id, costCentreIdLabel: label.value.name }] }))
const used = computed(() => Number(data.value?.budgetUsed ?? 0))
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Project">
    <div class="grid grid-cols-2 gap-2">
      <UButton color="neutral" variant="outline" icon="i-lucide-chart-gantt" class="justify-center" :to="`/projects/timeline/${record.id}`">Timeline</UButton>
      <UButton v-if="can('projects.sprint.view')" color="neutral" variant="outline" icon="i-lucide-iteration-cw" class="justify-center" :to="`/projects/sprints/${record.id}`">Sprints</UButton>
      <UButton v-if="can('projects.work_item.view')" color="neutral" variant="outline" icon="i-lucide-brick-wall" class="justify-center" :to="`/projects/work/${record.id}`">Quantities</UButton>
      <UButton v-if="open && can('projects.site_day.create')" color="neutral" variant="outline" icon="i-lucide-notebook-pen" class="justify-center" :to="newWith('projects.site_day', project.values, project.labels)">Add site day</UButton>
      <UButton v-if="open && can('projects.task.create')" color="neutral" variant="outline" icon="i-lucide-plus" class="justify-center" :to="newWith('projects.task', project.values, project.labels)">Add task</UButton>
      <UButton v-if="open && can('projects.time.create')" color="neutral" variant="outline" icon="i-lucide-clock" class="justify-center" :to="newWith('projects.time', project.values, project.labels)">Enter time</UButton>
      <UButton v-if="open && can('projects.project.bill')" color="neutral" variant="outline" icon="i-lucide-receipt-text" class="justify-center" @click="billing = true">{{ ['PREPAID', 'MEASURED', 'NONE'].includes(record.values.billing as string) ? 'Bill costs' : 'Make invoice' }}</UButton>
    </div>
  </section>
  <PrepaidPanel v-if="record.values.billing === 'PREPAID' && can('projects.money.see')" :record />
  <section v-if="data" class="panel p-4 text-sm" aria-label="Money">
    <h2 class="font-semibold">Profit so far</h2>
    <p class="mt-2 text-2xl font-semibold tabular-nums" :class="Number(data.profit) < 0 && 'text-bad'">{{ formatMoney(data.profit) }}<span v-if="data.margin !== null" class="ml-2 text-sm font-normal text-quiet">{{ formatNumber(data.margin) }}% of what was invoiced</span></p>
    <dl class="mt-3 space-y-1.5 tabular-nums">
      <div class="flex justify-between gap-3"><dt class="text-quiet">Invoiced, before tax</dt><dd>{{ formatMoney(data.income) }}</dd></div>
      <div class="flex justify-between gap-3"><dt class="text-quiet">{{ formatNumber(data.hours) }} approved hours</dt><dd>−{{ formatMoney(data.hoursCost) }}</dd></div>
      <div class="flex justify-between gap-3"><dt class="text-quiet">Bills and expenses</dt><dd>−{{ formatMoney(data.otherCosts) }}</dd></div>
    </dl>
    <template v-if="data.budget !== null">
      <div class="mt-4 h-2 overflow-hidden rounded-full bg-raised" role="progressbar" aria-label="Budget used" :aria-valuenow="used" aria-valuemin="0" aria-valuemax="100"><div class="h-full rounded-full" :class="used > 100 ? 'bg-bad' : 'bg-brand'" :style="{ width: `${Math.min(used, 100)}%` }" /></div>
      <p class="mt-1.5" :class="used > 100 ? 'text-bad' : 'text-quiet'">{{ formatNumber(data.budgetUsed ?? '0') }}% of the budget of {{ formatMoney(data.budget) }} is used.</p>
    </template>
    <p class="mt-3 text-quiet"><template v-if="data.toFinishHours === null">Add planned hours to tasks to see what finishing will cost.</template><template v-else-if="data.toFinish === null">{{ formatNumber(data.toFinishHours) }} planned hours are left. Add a cost per hour to see what they will cost.</template><template v-else>About {{ formatMoney(data.toFinish) }} more to finish ({{ formatNumber(data.toFinishHours) }} hours), {{ formatMoney(data.expectedCost) }} in the end.</template></p>
    <p v-if="Number(data.waitingHours)" class="mt-2 text-quiet">{{ formatNumber(data.waitingHours) }} hours are not approved yet.</p>
    <p v-if="Number(data.noCostHours)" class="mt-2 text-bad">{{ formatNumber(data.noCostHours) }} approved hours have no cost, so the profit looks too high.</p>
    <RouterLink :to="`/reports/projects.profit_detail?project=${record.id}`" class="link mt-3 inline-block">Every hour, cost and invoice</RouterLink>
    <p v-if="open && (can('accounting.cash_entry.create') || can('accounting.bill.create'))" class="mt-3 border-t border-line pt-3 text-quiet">Add a cost: <RouterLink v-if="can('accounting.cash_entry.create')" :to="cash" class="link">expense</RouterLink><template v-if="can('accounting.cash_entry.create') && can('accounting.bill.create')"> or </template><RouterLink v-if="can('accounting.bill.create')" :to="bill" class="link">supplier bill</RouterLink></p>
  </section>
  <ClientPanel v-if="open && type.canEdit" :record />
  <OrderDocumentsPanel :type :record />
  <BillDialog v-if="billing" :project="record.id" @close="billing = false" />
</template>

<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'
import { formatMoney, formatNumber } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import PageProblem from '../../core/ui/PageProblem.vue'
import { percent, type Costs } from './kit'

/** Whether a project earns money: what the finished work should have cost, what it did cost, and where it ends. */
const id = useRoute().params.id as string
const { data: c, error } = useQuery({ queryKey: ['construction', 'cost', id], queryFn: () => get<Costs>(`/api/construction/projects/${id}/cost`) })
const loss = computed(() => Number(c.value?.profit) < 0)
const late = computed(() => Number(c.value?.paid) < Number(c.value?.spent))
const over = computed(() => Number(c.value?.spent) - Number(c.value?.earned))
</script>

<template>
  <PageProblem v-if="error && !c" :text="error.message" />
  <USkeleton v-else-if="!c" class="h-96 rounded-xl" aria-label="Loading" />
  <template v-else>
    <PageHeader title="Budget and cost" :back="{ to: `/construction/site/${id}`, title: c.name }"><UButton color="neutral" variant="outline" icon="i-lucide-folder-kanban" :to="`/r/projects.project/${id}`">Project</UButton></PageHeader>
    <dl class="mb-5 grid grid-cols-2 gap-3 text-sm lg:grid-cols-4">
      <div class="panel p-4"><dt class="text-quiet">Agreed price</dt><dd class="mt-1 text-lg font-semibold tabular-nums">{{ formatMoney(c.value) }}</dd><dd v-if="Number(c.variations)" class="text-xs text-quiet">{{ formatMoney(c.variations) }} of it from variations</dd></div>
      <div class="panel p-4"><dt class="text-quiet">Budget</dt><dd class="mt-1 text-lg font-semibold tabular-nums">{{ formatMoney(c.budget) }}</dd></div>
      <div class="panel p-4"><dt class="text-quiet">Expected cost in the end</dt><dd class="mt-1 text-lg font-semibold tabular-nums">{{ formatMoney(c.expected) }}</dd></div>
      <div class="panel p-4"><dt class="text-quiet">{{ loss ? 'Loss in the end' : 'Left in the end' }}</dt><dd class="mt-1 text-lg font-semibold tabular-nums" :class="loss && 'text-bad'">{{ formatMoney(Math.abs(Number(c.profit))) }}<span v-if="percent(c.profit, c.value) !== null" class="text-sm font-normal text-quiet">, {{ Math.abs(percent(c.profit, c.value)!) }}%</span></dd></div>
    </dl>
    <section class="panel p-5 text-sm" aria-label="Parts of the work"><h2 class="text-base font-semibold">Parts of the work</h2><p class="mt-1 text-quiet">Spent is what approved day sheets say about people and machines. Materials are in the books, further down.</p>
      <div class="mt-3 overflow-x-auto" tabindex="0" aria-label="Table of the parts"><table class="w-full min-w-3xl"><thead><tr class="border-b border-line text-left text-quiet"><th class="py-2 pr-3 font-medium">Part</th><th class="py-2 pr-3 text-right font-medium">Price</th><th class="py-2 pr-3 text-right font-medium">Budget</th><th class="w-40 py-2 pr-3 font-medium">Measured</th><th class="py-2 pr-3 text-right font-medium">Should have cost</th><th class="py-2 pr-3 text-right font-medium">Spent</th><th class="py-2 text-right font-medium">Hours, of planned</th></tr></thead>
        <tbody class="divide-y divide-line"><tr v-for="p in c.parts" :key="p.section"><th scope="row" class="py-2.5 pr-3 text-left font-medium">{{ p.section }}</th><td class="py-2.5 pr-3 text-right tabular-nums">{{ formatMoney(p.value) }}</td><td class="py-2.5 pr-3 text-right tabular-nums">{{ formatMoney(p.budget) }}</td><td class="py-2.5 pr-3"><span v-if="percent(p.measuredValue, p.value) !== null" class="flex items-center gap-2"><span class="h-1.5 flex-1 overflow-hidden rounded-full bg-line"><span class="block h-full rounded-full bg-brand" :style="{ width: `${Math.min(100, percent(p.measuredValue, p.value)!)}%` }" /></span><span class="w-10 text-right tabular-nums">{{ percent(p.measuredValue, p.value) }}%</span></span></td><td class="py-2.5 pr-3 text-right tabular-nums">{{ formatMoney(p.earned) }}</td><td class="py-2.5 pr-3 text-right tabular-nums" :class="Number(p.spent) > Number(p.earned) && Number(p.earned) > 0 && 'text-bad'">{{ formatMoney(p.spent) }}</td><td class="py-2.5 text-right tabular-nums" :class="Number(p.plannedHours) > 0 && Number(p.hours) > Number(p.plannedHours) && 'text-bad'">{{ formatNumber(p.hours, 0) }}{{ Number(p.plannedHours) ? ` of ${formatNumber(p.plannedHours, 0)}` : '' }}</td></tr></tbody>
        <tfoot><tr class="border-t-2 border-line font-semibold"><th scope="row" class="py-2.5 pr-3 text-left">Together</th><td colspan="1" class="py-2.5 pr-3 text-right tabular-nums">{{ formatMoney(c.parts.reduce((n, p) => n + Number(p.value), 0)) }}</td><td class="py-2.5 pr-3 text-right tabular-nums">{{ formatMoney(c.budget) }}</td><td /><td class="py-2.5 pr-3 text-right tabular-nums">{{ formatMoney(c.earned) }}</td><td class="py-2.5 pr-3 text-right tabular-nums">{{ formatMoney(c.spent) }}</td><td /></tr></tfoot></table></div>
      <p v-if="over > 0" class="mt-3 rounded-md bg-error/10 p-3 text-bad">People and machines alone cost {{ formatMoney(over) }} more than all of the measured work should have. Look at the hours, or measure what is finished.</p></section>
    <section class="panel mt-5 max-w-2xl p-5 text-sm" aria-label="Where the end comes from"><h2 class="text-base font-semibold">Where the end comes from</h2>
      <dl class="mt-3 divide-y divide-line"><div class="flex justify-between gap-3 py-2"><dt>In the books<span class="block text-quiet">Bills, wages and stock with the label of this project</span></dt><dd class="tabular-nums">{{ formatMoney(c.paid) }}</dd></div><div class="flex justify-between gap-3 py-2"><dt>What the measured work should have cost<span class="block text-quiet">{{ late ? 'Counts now, because the books know less than the day sheets' : 'Does not count, because the books know more' }}</span></dt><dd class="tabular-nums">{{ formatMoney(c.earned) }}</dd></div><div class="flex justify-between gap-3 py-2"><dt>Still to come<span class="block text-quiet">Budget of the work that is not measured yet</span></dt><dd class="tabular-nums">{{ formatMoney(c.toCome) }}</dd></div><div class="flex justify-between gap-3 py-2"><dt>Agreed with subcontractors, not billed yet<span class="block text-quiet">Part of what is still to come</span></dt><dd class="tabular-nums">{{ formatMoney(c.committed) }}</dd></div><div class="flex justify-between gap-3 py-2"><dt>Billed to the client</dt><dd class="tabular-nums">{{ formatMoney(c.invoiced) }}</dd></div></dl></section>
  </template>
</template>

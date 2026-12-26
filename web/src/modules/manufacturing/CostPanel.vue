<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatMoney, formatNumber } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'

const props = defineProps<{ order: string; version: number }>()
interface Line { what: string; detail: string | null; date: string; quantity: string | null; unit: string | null; rate: string; amount: string }
interface Cost { plannedMaterials: string; plannedWork: string; plannedOverhead: string; materials: string; labour: string; machine: string; outside: string; overhead: string; finished: string; scrap: string; unfinished: string; made: string; each: string | null; plannedEach: string; lines: Line[] }
const { data } = useQuery({ queryKey: computed(() => ['list', 'production-cost', props.order, props.version]), queryFn: () => get<Cost>(`/api/manufacturing/orders/${props.order}/cost`) })
const open = ref(false)
const rows = computed(() => (data.value ? [
  { title: 'Materials', real: data.value.materials, plan: data.value.plannedMaterials },
  { title: Number(data.value.outside) ? 'Labour, machines and outside work' : 'Labour and machines', real: String(Number(data.value.labour) + Number(data.value.machine) + Number(data.value.outside)), plan: data.value.plannedWork },
  { title: 'Overhead', real: data.value.overhead, plan: data.value.plannedOverhead },
] : []))
const sum = (key: 'real' | 'plan') => rows.value.reduce((n, r) => n + Number(r[key]), 0)
</script>

<template>
  <section v-if="data" class="panel p-4 text-sm" aria-label="Cost">
    <h2 class="font-semibold">Cost</h2>
    <p class="mt-2 text-2xl font-semibold tabular-nums">{{ formatMoney(data.each ?? data.plannedEach) }}<span class="ml-2 text-sm font-normal text-quiet">{{ data.each === null ? 'planned for each' : `each, planned ${formatMoney(data.plannedEach)}` }}</span></p>
    <table class="mt-3 w-full tabular-nums">
      <thead class="text-quiet"><tr><th class="py-1 text-left font-normal">Put in</th><th class="py-1 text-right font-normal">Real</th><th class="py-1 text-right font-normal">Planned</th></tr></thead>
      <tbody><tr v-for="r in rows" :key="r.title"><td class="py-1">{{ r.title }}</td><td class="py-1 text-right">{{ formatMoney(r.real) }}</td><td class="py-1 text-right text-quiet">{{ formatMoney(r.plan) }}</td></tr></tbody>
      <tfoot class="border-t border-line font-medium"><tr><td class="py-1.5">Together</td><td class="py-1.5 text-right">{{ formatMoney(sum('real')) }}</td><td class="py-1.5 text-right text-quiet">{{ formatMoney(sum('plan')) }}</td></tr></tfoot>
    </table>
    <dl class="mt-3 space-y-1 border-t border-line pt-3 tabular-nums">
      <div class="flex justify-between gap-3"><dt class="text-quiet">In {{ formatNumber(data.made) }} products</dt><dd>{{ formatMoney(data.finished) }}</dd></div>
      <div v-if="Number(data.scrap)" class="flex justify-between gap-3"><dt class="text-quiet">In what went wrong</dt><dd>{{ formatMoney(data.scrap) }}</dd></div>
      <div v-if="Number(data.unfinished)" class="flex justify-between gap-3"><dt class="text-quiet">Not finished yet</dt><dd>{{ formatMoney(data.unfinished) }}</dd></div>
    </dl>
    <button v-if="data.lines.length" type="button" class="link mt-3" @click="open = true">Every material and minute</button>
    <ModalDialog v-if="open" title="What this order cost" wide @close="open = false">
      <div class="-mx-2 overflow-x-auto"><table class="table">
        <thead><tr><th>What</th><th>Day</th><th class="text-right">Amount</th><th class="text-right">Rate</th><th class="text-right">Cost</th></tr></thead>
        <tbody><tr v-for="(l, i) in data.lines" :key="i"><td>{{ l.what }}<span v-if="l.detail" class="block text-quiet">{{ l.detail }}</span></td><td class="whitespace-nowrap">{{ formatDate(l.date) }}</td><td class="text-right whitespace-nowrap tabular-nums">{{ l.quantity === null ? '' : `${formatNumber(l.quantity)} ${l.unit}` }}</td>
          <td class="text-right whitespace-nowrap tabular-nums">{{ l.unit === null ? `${formatNumber(l.rate)}%` : l.unit === 'min' ? `${formatMoney(l.rate)} an hour` : formatMoney(l.rate) }}</td><td class="text-right whitespace-nowrap tabular-nums">{{ formatMoney(l.amount) }}</td></tr></tbody>
      </table></div>
    </ModalDialog>
  </section>
</template>

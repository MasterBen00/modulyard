<script setup lang="ts">
import { formatMoney, formatNumber } from '../../core/format'
import type { Bill } from './shared'

/** What a bill is made of. Our own pages and the customer's page show the same. */
const { bill, money = (v: string) => formatMoney(v), total = 'Total' } = defineProps<{ bill: Bill; money?: (value: string) => string; total?: string }>()
</script>

<template>
  <ul class="divide-y divide-line text-sm">
    <li v-for="(l, i) in bill.lines" :key="i" class="flex justify-between gap-4 py-2 first:pt-0">
      <span class="min-w-0 break-words">{{ l.description }}<span v-if="Number(l.quantity) !== 1 || Number(l.discount)" class="block text-quiet">{{ formatNumber(l.quantity) }} × {{ money(l.price) }}{{ Number(l.discount) ? `, ${formatNumber(l.discount)}% off` : '' }}</span></span>
      <span class="shrink-0 tabular-nums">{{ money(l.amount) }}</span>
    </li>
    <li v-if="Number(bill.tax)" class="flex justify-between gap-4 py-2 text-quiet"><span>Tax</span><span class="tabular-nums">{{ money(bill.tax) }}</span></li>
    <li v-if="Number(bill.rounding)" class="flex justify-between gap-4 py-2 text-quiet"><span>Rounding</span><span class="tabular-nums">{{ money(bill.rounding) }}</span></li>
    <li class="flex justify-between gap-4 pt-2 font-semibold"><span>{{ Number(bill.total) < 0 ? 'Given back' : total }}</span><span class="tabular-nums">{{ money(Number(bill.total) < 0 ? bill.total.replace('-', '') : bill.total) }}</span></li>
  </ul>
</template>

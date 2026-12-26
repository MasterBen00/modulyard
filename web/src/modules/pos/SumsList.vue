<script setup lang="ts">
import { formatMoney } from '../../core/format'
import type { ShiftSums } from './types'

defineProps<{ sums: ShiftSums; hideCash?: boolean }>()
</script>

<template>
  <dl class="grid grid-cols-[1fr_auto] gap-x-4 gap-y-1.5 text-sm [&>dd]:text-right [&>dd]:tabular-nums [&>dt]:text-quiet">
    <dt>Receipts</dt><dd>{{ sums.receipts }}{{ sums.returns ? `, ${sums.returns} returns` : '' }}</dd>
    <dt>Sold, with tax</dt><dd class="font-medium">{{ formatMoney(sums.total) }}</dd>
    <dt>Tax</dt><dd>{{ formatMoney(sums.tax) }}</dd>
    <template v-if="Number(sums.deposits)"><dt>Deposits for kept goods</dt><dd>{{ formatMoney(sums.deposits) }}</dd></template>
    <template v-for="m in sums.methods.filter((x) => !hideCash || x.kind !== 'CASH')" :key="m.methodId"><dt>{{ m.name }}</dt><dd>{{ formatMoney(m.amount) }}</dd></template>
    <template v-if="!hideCash"><dt>Cash at the start</dt><dd>{{ formatMoney(sums.opening) }}</dd><dt>Cash put in</dt><dd>{{ formatMoney(sums.in) }}</dd><dt>Cash taken out</dt><dd>{{ formatMoney(sums.out) }}</dd><dt>Cash that should be there</dt><dd class="font-medium">{{ formatMoney(sums.cash) }}</dd></template>
    <template v-if="sums.sellers.length > 1"><template v-for="s in sums.sellers" :key="s.name"><dt>{{ s.name }}</dt><dd>{{ formatMoney(s.total) }}</dd></template></template>
  </dl>
</template>

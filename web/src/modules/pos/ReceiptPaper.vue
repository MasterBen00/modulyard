<script setup lang="ts">
import { formatMoment, formatMoney } from '../../core/format'
import { subtract } from './money'
import { quantityText } from './printer'
import type { Receipt, Start } from './types'

defineProps<{ receipt: Receipt; start: Start }>()
</script>

<template>
  <div class="till-paper bg-white px-3 py-4 text-[12px] leading-snug text-black">
    <p class="text-center text-sm font-bold">{{ start.company.name }}</p>
    <p v-if="start.company.details" class="text-center whitespace-pre-line">{{ start.company.details }}</p>
    <p v-if="Number(receipt.total) < 0" class="mt-2 text-center font-bold">RETURN</p>
    <div class="mt-2 flex justify-between gap-2"><span>{{ receipt.number }}</span><span>{{ formatMoment(receipt.soldAt) }}</span></div>
    <p>{{ [receipt.cashier, receipt.customer].filter(Boolean).join(', ') }}</p>
    <div class="my-2 border-t border-dashed border-black" />
    <div v-for="(l, i) in receipt.lines" :key="i" class="mb-1">
      <p>{{ l.description }}</p>
      <div class="flex justify-between gap-2 tabular-nums"><span class="pl-2">{{ quantityText(l) }}</span><span>{{ formatMoney(l.amount) }}</span></div>
      <p v-if="l.note" class="pl-2 italic">{{ l.note }}</p>
    </div>
    <div class="my-2 border-t border-dashed border-black" />
    <div v-if="Number(receipt.tax)" class="flex justify-between tabular-nums"><span>{{ receipt.included ? 'Tax in the prices' : 'Tax' }}</span><span>{{ formatMoney(receipt.tax) }}</span></div>
    <div v-if="Number(receipt.rounding)" class="flex justify-between tabular-nums"><span>Rounding</span><span>{{ formatMoney(receipt.rounding) }}</span></div>
    <div class="flex justify-between text-sm font-bold tabular-nums"><span>Total {{ start.company.currency }}</span><span>{{ formatMoney(receipt.total) }}</span></div>
    <div v-if="receipt.tip" class="flex justify-between tabular-nums"><span>Tip</span><span>{{ formatMoney(receipt.tip) }}</span></div>
    <div v-for="(p, i) in receipt.payments" :key="i" class="mt-1 tabular-nums">
      <div class="flex justify-between"><span>{{ p.name }} {{ p.reference }}</span><span>{{ formatMoney(p.received ?? p.amount) }}</span></div>
      <div v-if="p.received && Number(p.received) !== Number(p.amount)" class="flex justify-between"><span>Change</span><span>{{ formatMoney(subtract(p.received, p.amount)) }}</span></div>
    </div>
    <p v-if="start.settings.receiptNote" class="mt-3 text-center whitespace-pre-line">{{ start.settings.receiptNote }}</p>
  </div>
</template>

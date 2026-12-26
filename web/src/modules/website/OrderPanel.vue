<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatMoney, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'

interface View { url: string; lines: { line: string; description: string; quantity: string; amount: string; delivered: string; returned: string }[]; invoices: { id: string; number: string; kind: string }[]; returnNote: string | null }
const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: computed(() => ['website-order', props.record.id, props.record.version]), queryFn: () => get<View>(`/api/website/orders/${props.record.id}`) })
const copy = () => attempt(() => navigator.clipboard.writeText(data.value!.url), 'Copied')
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="What was ordered">
    <h2 class="font-semibold">What was ordered</h2>
    <USkeleton v-if="!data" class="h-24 w-full" aria-label="Loading" />
    <template v-else>
      <ul class="divide-y divide-line">
        <li v-for="l in data.lines" :key="l.line" class="flex justify-between gap-3 py-2"><span class="min-w-0 break-words">{{ formatNumber(l.quantity) }} x {{ l.description }}<span v-if="Number(l.returned)" class="block text-quiet">{{ formatNumber(l.returned) }} sent back</span></span><span class="shrink-0 tabular-nums">{{ formatMoney(l.amount) }}</span></li>
      </ul>
      <UAlert v-if="data.returnNote !== null" color="warning" variant="subtle" icon="i-lucide-undo-2" title="The customer wants to send something back" :description="data.returnNote || undefined" />
      <p v-if="data.invoices.length" class="flex flex-wrap gap-x-3 gap-y-1">
        <template v-for="i in data.invoices" :key="i.id"><RouterLink v-if="can('accounting.invoice.view')" :to="`/r/accounting.invoice/${i.id}`" class="text-brand hover:underline">{{ i.kind === 'CREDIT' ? 'Credit note' : 'Invoice' }} {{ i.number }}</RouterLink><span v-else>{{ i.number }}</span></template>
      </p>
      <div class="flex flex-wrap gap-2">
        <UButton :to="`/r/sales.order/${record.values.orderId}`" color="neutral" variant="outline" icon="i-lucide-clipboard-list">Sales order</UButton>
        <UButton :to="data.url" target="_blank" color="neutral" variant="outline" icon="i-lucide-external-link">Customer's page</UButton>
        <UButton color="neutral" variant="ghost" icon="i-lucide-copy" @click="copy">Copy its link</UButton>
      </div>
    </template>
  </section>
</template>

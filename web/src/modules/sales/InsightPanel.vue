<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatMoney, formatNumber } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import BuildDialog from './BuildDialog.vue'
import IdeasBox from './IdeasBox.vue'
import OrderBillingPanel from './OrderBillingPanel.vue'
import OrderProjectPanel from './OrderProjectPanel.vue'

/** What a seller wants to know: how prices came about, what is earned, what is in stock, and whether the customer pays. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Line {
  description: string; why: string[]; list: string | null; price: string; discount: string | null; off: string; tax: string; amount: string
  cost: string | null; margin: string | null; low: boolean; needed: string | null; available: string | null; nextOn: string | null
}
interface FulfillmentLine {
  id: string; description: string; ordered: string; delivered: string | null; remaining: string | null; returned: string | null; netBilled: string
}
interface View {
  lines: Line[]; margin: string | null; marginPercent: string | null; minMargin: string
  credit: { limit: string | null; owed: string; overdue: string; problem: string | null }
  fulfillment: { promisedOn: string | null; lines: FulfillmentLine[] } | null
}
const { data } = useQuery({ queryKey: computed(() => ['sales-insight', props.record.id, props.record.version]), queryFn: () => get<View>(`/api/sales/insight/${props.type.key}/${props.record.id}`) })
const building = ref(false)
const builds = useQuery({ queryKey: ['sales-builds'], queryFn: () => get<{ id: string; name: string; about: string | null }[]>('/api/sales/builds'), enabled: () => can(`${props.type.key}.create`) })
const short = (l: Line) => l.needed !== null && l.available !== null && props.record.values.state !== 'CONFIRMED' && Number(l.available) < Number(l.needed)
</script>

<template>
  <section v-if="data?.fulfillment?.lines.length" class="panel space-y-2 p-4 text-sm" aria-label="Order progress">
    <h2 class="font-semibold">Order progress</h2>
    <p v-if="data.fulfillment.promisedOn" class="text-quiet">Promised for {{ formatDate(data.fulfillment.promisedOn) }}</p>
    <ul class="divide-y divide-line">
      <li v-for="line in data.fulfillment.lines" :key="line.id" class="space-y-1 py-2.5 last:pb-0">
        <p class="font-medium break-words">{{ line.description }}</p>
        <dl class="flex flex-wrap gap-x-4 gap-y-1 tabular-nums">
          <div><dt class="text-quiet">Ordered</dt><dd>{{ formatNumber(line.ordered) }}</dd></div>
          <div v-if="line.delivered !== null"><dt class="text-quiet">Delivered</dt><dd>{{ formatNumber(line.delivered) }}</dd></div>
          <div v-if="line.remaining !== null"><dt class="text-quiet">To deliver</dt><dd>{{ formatNumber(line.remaining) }}</dd></div>
          <div v-if="line.returned !== null"><dt class="text-quiet">Returned</dt><dd>{{ formatNumber(line.returned) }}</dd></div>
          <div><dt class="text-quiet">Billed after credits</dt><dd>{{ formatNumber(line.netBilled) }}</dd></div>
        </dl>
      </li>
    </ul>
  </section>
  <OrderBillingPanel v-if="type.key === 'sales.order'" :id="record.id" />
  <OrderProjectPanel v-if="type.key === 'sales.order'" :id="record.id" />
  <UButton v-if="type.key === 'sales.order' && !record.archived && ['DRAFT', 'HELD', 'WAITING'].includes(String(record.values.state)) && can('risk.transaction_hold.create')"
    size="sm" color="neutral" variant="outline" :to="newWith('risk.transaction_hold', { recordType: type.key, recordId: record.id }, {})">Add transaction hold</UButton>
  <section v-if="data" class="panel space-y-4 p-4 text-sm" aria-label="Prices, stock and credit">
    <div>
      <h2 class="mb-2 font-semibold">Prices and stock</h2>
      <ul class="divide-y divide-line">
        <li v-for="(l, i) in data.lines" :key="i" class="py-2.5 first:pt-0">
          <div class="flex justify-between gap-3"><p class="min-w-0 font-medium break-words">{{ l.description }}</p><p v-if="l.margin !== null" class="shrink-0 tabular-nums" :class="l.low ? 'text-bad' : 'text-quiet'">{{ formatNumber(l.margin) }}% margin</p></div>
          <p v-if="l.low" class="text-bad">This earns less than your lowest margin of {{ formatNumber(data.minMargin) }}%.</p>
          <p v-if="l.available !== null" :class="short(l) ? 'text-bad' : 'text-quiet'">{{ formatNumber(l.available) }} free in stock<template v-if="Number(l.needed)">, {{ formatNumber(l.needed) }} still to deliver</template><template v-if="short(l)">. {{ l.nextOn ? `More is expected on ${formatDate(l.nextOn)}.` : 'Nothing more is ordered yet.' }}</template></p>
          <details class="mt-1">
            <summary class="link cursor-pointer">How the price came about</summary>
            <ol class="mt-2 space-y-1 border-l-2 border-line pl-3">
              <li v-for="w in l.why" :key="w">{{ w }}.</li>
              <li v-if="!l.why.length">No price list has a price for this, so it was typed.</li>
              <li v-else-if="Number(l.price) !== Number(l.list)">Changed by hand to {{ formatMoney(l.price) }}.</li>
              <li v-if="Number(l.discount ?? 0)">{{ formatNumber(l.discount!) }}% discount given by hand.</li>
              <li v-if="Number(l.off)">Together {{ formatNumber(l.off) }}% below the list price.</li>
              <li v-if="Number(l.tax)">Tax on the line: {{ formatMoney(l.tax) }}.</li>
              <li class="font-medium">Line amount: {{ formatMoney(l.amount) }}.</li>
            </ol>
          </details>
        </li>
      </ul>
      <p v-if="data.margin !== null" class="flex justify-between gap-3 border-t border-line pt-2.5 font-medium"><span>Margin</span><span class="tabular-nums">{{ formatMoney(data.margin) }} ({{ formatNumber(data.marginPercent!) }}%)</span></p>
    </div>
    <div class="border-t border-line pt-4">
      <h2 class="mb-2 font-semibold">Credit</h2>
      <p v-if="data.credit.problem" class="mb-2 text-bad">{{ data.credit.problem }}</p>
      <dl class="space-y-1 tabular-nums">
        <div class="flex justify-between gap-3"><dt class="text-quiet">Owes now</dt><dd>{{ formatMoney(data.credit.owed) }}</dd></div>
        <div v-if="Number(data.credit.overdue)" class="flex justify-between gap-3"><dt class="text-quiet">Overdue</dt><dd class="text-bad">{{ formatMoney(data.credit.overdue) }}</dd></div>
        <div class="flex justify-between gap-3"><dt class="text-quiet">Credit limit</dt><dd>{{ data.credit.limit === null ? 'No limit' : formatMoney(data.credit.limit) }}</dd></div>
      </dl>
    </div>
    <div v-if="record.values.state === 'DRAFT' && builds.data.value?.length" class="border-t border-line pt-4"><UButton color="neutral" variant="outline" icon="i-lucide-blocks" @click="building = true">Put a product together</UButton></div>
    <BuildDialog v-if="building && builds.data.value" :type="type.key" :record="record" :builds="builds.data.value" @close="building = false" />
    <IdeasBox :type="type" :record="record" />
  </section>
</template>

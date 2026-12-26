<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatMoney, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Effect {
  product: string; before: number | null; after: number; stepsGone: string[]; stepsNew: string[]; costBefore: string | null; costAfter: string | null
  parts: { item: string; name: string; unit: string; before: string | null; after: string | null; stock: string; incoming: string }[]
  orders: { id: string; number: string; state: string; quantity: string; due: string }[]; usedIn: { list: string; name: string; product: string }[]
}
const { data, error } = useQuery({ queryKey: computed(() => ['list', 'change', props.record.id, props.record.version]), queryFn: () => get<Effect>(`/api/manufacturing/changes/${props.record.id}/effect`) })
const states: Record<string, string> = { PLANNED: 'Planned', RELEASED: 'Ready to start', DOING: 'Being made' }
const kind = (p: Effect['parts'][number]) => (p.before === null ? 'New' : p.after === null ? 'Not used any more' : 'Other amount')
</script>

<template>
  <p v-if="error" role="alert" class="panel p-4 text-sm text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-40" aria-label="Loading" />
  <section v-else class="panel p-4 text-sm" aria-label="What it touches">
    <h2 class="font-semibold">What it touches</h2>
    <p class="mt-1 text-quiet">{{ data.product }}, {{ data.before === null ? `version ${data.after} is the first one` : `version ${data.before} to ${data.after}` }}</p>
    <p v-if="data.costAfter !== null" class="mt-3"><span class="text-xl font-semibold tabular-nums">{{ formatMoney(data.costAfter) }}</span> <span class="text-quiet">each{{ data.costBefore !== null ? `, it was ${formatMoney(data.costBefore)}` : '' }}</span></p>
    <h3 class="mt-4 font-medium">Materials for one</h3>
    <ul v-if="data.parts.length" class="mt-1 divide-y divide-line border-y border-line">
      <li v-for="p in data.parts" :key="p.item" class="py-2">
        <div class="flex justify-between gap-3"><RouterLink class="link min-w-0 break-words" :to="`/r/catalogue.item/${p.item}`">{{ p.name }}</RouterLink><span class="shrink-0 tabular-nums">{{ p.before === null ? '0' : formatNumber(p.before) }} → {{ p.after === null ? '0' : formatNumber(p.after) }} {{ p.unit }}</span></div>
        <p class="text-xs text-quiet">{{ kind(p) }}. {{ formatNumber(p.stock) }} in stock{{ Number(p.incoming) ? `, ${formatNumber(p.incoming)} on the way` : '' }}</p>
      </li>
    </ul>
    <p v-else class="mt-1 text-quiet">The same as before.</p>
    <p v-if="data.stepsNew.length" class="mt-3"><span class="text-quiet">New steps:</span> {{ data.stepsNew.join(', ') }}</p>
    <p v-if="data.stepsGone.length" class="mt-1"><span class="text-quiet">Steps that go away:</span> {{ data.stepsGone.join(', ') }}</p>
    <h3 class="mt-4 font-medium">Open orders</h3>
    <ul v-if="data.orders.length" class="mt-1 max-h-56 divide-y divide-line overflow-y-auto border-y border-line"><li v-for="o in data.orders" :key="o.id" class="flex justify-between gap-3 py-1.5"><RouterLink class="link" :to="`/r/manufacturing.order/${o.id}`">{{ o.number }}</RouterLink><span class="text-right text-quiet">{{ formatNumber(o.quantity) }}, {{ states[o.state] }}, {{ formatDate(o.due) }}</span></li></ul>
    <p v-else class="mt-1 text-quiet">None.</p>
    <p v-if="data.orders.some((o) => o.state !== 'PLANNED')" class="mt-1 text-quiet">Orders that are ready or being made keep the old version.</p>
    <template v-if="data.usedIn.length"><h3 class="mt-4 font-medium">Part of these products</h3><p class="mt-1"><template v-for="(u, i) in data.usedIn" :key="u.list">{{ i ? ', ' : '' }}<RouterLink class="link" :to="`/r/manufacturing.material_list/${u.list}`">{{ u.product }}</RouterLink></template></p></template>
  </section>
</template>

<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'

/** How far a shipment is, and the dates that must not be missed. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface View { warnings: { text: string; on: string; late: boolean }[]; papersHere: number; papers: number; planned: string; real: string; received: number; orders: number }
const { data } = useQuery({ queryKey: computed(() => ['records', 'shipment', props.record.id, props.record.version]), queryFn: () => get<View>(`/api/purchasing/shipments/${props.record.id}`) })
const v = computed(() => props.record.values as Record<string, string | null>)
const order = ['PLANNED', 'SHIPPED', 'ARRIVED', 'CLEARED', 'DONE']
const at = computed(() => order.indexOf(v.value.state ?? ''))
const steps = computed(() => [
  { title: 'Planned', icon: 'i-lucide-clipboard-list', day: null },
  { title: 'On the way', icon: v.value.way === 'AIR' ? 'i-lucide-plane' : v.value.way === 'SEA' ? 'i-lucide-ship' : 'i-lucide-truck', day: v.value.shippedOn },
  { title: 'Arrived', icon: 'i-lucide-anchor', day: v.value.arrivedOn },
  { title: 'Through customs', icon: 'i-lucide-stamp', day: v.value.clearedOn },
  { title: 'Finished', icon: 'i-lucide-check', day: null },
])
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Way of the shipment">
    <ol v-if="at >= 0" class="space-y-3">
      <li v-for="(s, i) in steps" :key="s.title" class="flex items-center gap-3" :aria-current="i === at ? 'step' : undefined">
        <span class="grid size-7 shrink-0 place-items-center rounded-full border" :class="i <= at ? 'border-brand bg-brand/10 text-brand' : 'border-line text-quiet'"><UIcon :name="s.icon" class="size-4" /></span>
        <span class="flex-1" :class="i === at ? 'font-semibold' : { 'text-quiet': i > at }">{{ s.title }}</span><span v-if="s.day" class="text-quiet">{{ formatDate(s.day) }}</span>
      </li>
    </ol>
    <ul v-if="data?.warnings.length" class="mt-4 space-y-1.5 border-t border-line pt-3" aria-label="Dates to keep">
      <li v-for="w in data.warnings" :key="w.text" class="flex gap-2" :class="{ 'text-bad': w.late }"><UIcon :name="w.late ? 'i-lucide-circle-alert' : 'i-lucide-clock'" class="mt-0.5 size-4 shrink-0" /><span class="flex-1">{{ w.text }}</span><span class="whitespace-nowrap">{{ formatDate(w.on) }}</span></li>
    </ul>
    <dl v-if="data" class="mt-4 grid grid-cols-[1fr_auto] gap-x-4 gap-y-1 border-t border-line pt-3">
      <dt class="text-quiet">Papers here</dt><dd class="text-right">{{ data.papersHere }} of {{ data.papers }}</dd>
      <dt class="text-quiet">Orders received in full</dt><dd class="text-right">{{ data.received }} of {{ data.orders }}</dd>
      <dt class="text-quiet">Costs expected</dt><dd class="text-right">{{ formatMoney(data.planned) }}</dd>
      <dt class="text-quiet">Real costs so far</dt><dd class="text-right">{{ formatMoney(data.real) }}</dd>
    </dl>
    <RouterLink v-if="v.costDocumentId" :to="`/r/inventory.landed_cost/${v.costDocumentId}`" class="link mt-3 inline-block">Look at the extra costs and post them</RouterLink>
  </section>
</template>

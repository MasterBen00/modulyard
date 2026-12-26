<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatMoney, formatNumber, today } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Offer { id: string; contact: string; supplier: string; price: string; unit: string; minQuantity: string; each: string; days: number | null; startsOn: string; endsOn: string | null; best: boolean }
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'offers']), queryFn: () => get<Offer[]>(`/api/purchasing/items/${props.record.id}/prices`), enabled: can('purchasing.supplier_price.view') })
</script>

<template>
  <section v-if="data?.length" class="panel p-4 text-sm" aria-label="Suppliers' prices">
    <h2 class="font-semibold">Suppliers' prices</h2>
    <ul class="mt-3 space-y-3">
      <li v-for="o in data" :key="o.id" class="flex justify-between gap-3">
        <div class="min-w-0"><RouterLink :to="`/r/purchasing.supplier_price/${o.id}`" class="link break-words">{{ o.supplier }}</RouterLink>
          <p class="text-quiet">{{ [Number(o.minQuantity) > 1 && `from ${formatNumber(o.minQuantity)}`, o.days !== null && `${o.days} ${o.days === 1 ? 'day' : 'days'}`, o.startsOn > today() && `starts ${formatDate(o.startsOn)}`, o.endsOn && `until ${formatDate(o.endsOn)}`].filter(Boolean).join(', ') }}</p></div>
        <div class="shrink-0 text-right"><p class="tabular-nums" :class="{ 'font-semibold text-success': o.best }">{{ formatMoney(o.price) }}</p><p class="text-quiet">{{ o.unit }}{{ Number(o.each) !== Number(o.price) ? `, ${formatMoney(o.each)} for one` : '' }}</p></div>
      </li>
    </ul>
  </section>
</template>

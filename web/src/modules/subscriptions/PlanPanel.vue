<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { API, priceText, type Price } from './shared'

const props = defineProps<{ type: RecordType; record: Rec }>()
const { data, error } = useQuery({ queryKey: computed(() => ['subscriptions', 'prices', props.record.id]), queryFn: () => get<Price[]>(`${API}/plans/${props.record.id}/prices`), enabled: can('subscriptions.price.view') })
/** Starts with what the newest one costs, so only the difference has to be typed. */
const next = computed(() => {
  const last = data.value?.[0]
  const same = last ? { kind: last.kind, basePrice: last.basePrice, unitPrice: last.unitPrice, unit: last.unit, included: last.included, stepping: last.stepping, setupFee: last.setupFee, steps: last.steps } : {}
  return newWith('subscriptions.price', { planId: props.record.id, ...same }, { planId: props.record.values.name as string })
})
</script>

<template>
  <section v-if="can('subscriptions.price.view')" class="panel space-y-3 p-4 text-sm" aria-label="Price versions">
    <div><h2 class="font-semibold">Price versions</h2><p class="mt-0.5 text-quiet">New customers get the newest one. Everyone else keeps theirs until you move them.</p></div>
    <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="h-20 w-full" aria-label="Loading" />
    <p v-else-if="!data.length">There is no price yet, so nobody can start with this.</p>
    <ul v-else class="divide-y divide-line">
      <li v-for="p in data" :key="p.id" class="py-2.5">
        <div class="flex flex-wrap items-center gap-2"><RouterLink :to="`/r/subscriptions.price/${p.id}`" class="link">Version {{ p.number }}</RouterLink><UBadge v-if="p.current" color="success" variant="subtle" class="rounded-full">For new customers</UBadge><UBadge v-else-if="p.archived" color="neutral" variant="outline" class="rounded-full">Archived</UBadge></div>
        <p class="mt-0.5 break-words">{{ priceText(p, formatMoney) }}</p>
        <p class="text-quiet">From {{ formatDate(p.startsOn) }}, {{ p.customers === 1 ? '1 subscription' : `${p.customers} subscriptions` }}</p>
      </li>
    </ul>
    <UButton v-if="!record.archived && can('subscriptions.price.create')" color="neutral" variant="outline" icon="i-lucide-plus" :to="next">New price version</UButton>
  </section>
</template>

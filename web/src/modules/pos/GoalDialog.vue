<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { formatDate } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { amount, ask, cashier } from './till'

defineEmits<{ close: [] }>()
interface Goal { from: string; to: string; amount: string; sold: string; percent: string; days: number; aDay: string }
const { data, error } = useQuery({ queryKey: ['pos', 'goal', cashier.value?.id], queryFn: () => ask<Goal[]>('GET', `/api/pos/goals/${cashier.value!.id}`), staleTime: 0 })
</script>

<template>
  <ModalDialog :title="`Goal of ${cashier?.name}`" @close="$emit('close')">
    <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
    <p v-else-if="data && !data.length" class="text-sm text-quiet">There is no goal for these days.</p>
    <div v-for="g in data" :key="g.from" class="space-y-3">
      <p class="text-2xl font-semibold">{{ amount(g.sold) }} <span class="text-base font-normal text-quiet">of {{ amount(g.amount) }}</span></p>
      <div class="h-2.5 overflow-hidden rounded-full bg-raised" role="progressbar" :aria-valuenow="Math.min(100, Math.max(0, Number(g.percent)))" aria-valuemin="0" aria-valuemax="100" aria-label="Reached"><div class="h-full rounded-full bg-primary" :style="{ width: `${Math.min(100, Math.max(0, Number(g.percent)))}%` }" /></div>
      <p class="text-sm">{{ g.percent }}% reached. {{ Number(g.aDay) > 0 ? `${amount(g.aDay)} a day until ${formatDate(g.to)} gets you there.` : 'You made it.' }}</p>
      <p class="text-sm text-quiet">Sales before tax since {{ formatDate(g.from) }}, less what came back.</p>
    </div>
  </ModalDialog>
</template>

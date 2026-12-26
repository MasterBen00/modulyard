<script setup lang="ts">
import { formatNumber } from '../../core/format'
import { inOrder } from './results'

defineProps<{ counts: Record<string, number> }>()
</script>

<template>
  <div>
    <p class="text-2xl font-semibold tabular-nums">{{ formatNumber(counts.INCLUDED ?? 0) }} <span class="text-sm font-normal text-quiet">{{ counts.INCLUDED === 1 ? 'person can' : 'people can' }} get mail</span></p>
    <ul v-if="inOrder(counts).length" class="mt-2 space-y-1"><li v-for="x in inOrder(counts)" :key="x.reason" class="flex justify-between gap-3"><span class="text-quiet">{{ x.title }}</span><span class="tabular-nums">{{ formatNumber(x.count) }}</span></li></ul>
  </div>
</template>

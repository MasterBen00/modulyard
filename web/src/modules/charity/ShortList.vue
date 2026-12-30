<script setup lang="ts">
import { formatDate, formatMoney } from '../../core/format'
import { STATES, type Short } from './kit'

/** Gifts or help, one line each. */
defineProps<{ rows: Short[]; type: string; names?: boolean; usual?: string }>()
</script>

<template>
  <ul class="divide-y divide-line"><li v-for="g in rows" :key="g.id" class="flex justify-between gap-3 py-2"><span class="min-w-0 break-words"><RouterLink :to="`/r/${type}/${g.id}`" class="link">{{ names ? g.name : g.what || g.number }}</RouterLink><span class="block text-quiet">{{ formatDate(g.date) }}<template v-if="g.state !== (usual ?? 'RECEIVED')">, {{ STATES[g.state] }}</template></span></span><span class="shrink-0 tabular-nums">{{ formatMoney(g.amount) }}</span></li></ul>
</template>

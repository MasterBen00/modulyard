<script setup lang="ts">
import { computed } from 'vue'
import { formatMoney } from '../../core/format'
import { reached } from './kit'

/** What came in for something, next to its goal. */
const props = defineProps<{ raised: string | number; matched?: string | number; goal: string | null; currency?: string; big?: boolean }>()
const share = computed(() => reached(props.raised, props.matched ?? 0, props.goal))
const sum = computed(() => Number(props.raised) + Number(props.matched ?? 0))
</script>

<template>
  <div><p class="flex flex-wrap items-baseline justify-between gap-x-3"><span class="font-semibold tabular-nums" :class="big && 'text-2xl'">{{ formatMoney(sum, currency) }}</span><span v-if="Number(goal)" class="text-quiet">{{ share.percent }}% of {{ formatMoney(goal, currency) }}</span></p>
    <div v-if="Number(goal)" class="mt-1.5 overflow-hidden rounded-full bg-line" :class="big ? 'h-2.5' : 'h-1.5'" role="progressbar" aria-label="Of the goal" :aria-valuenow="share.percent" aria-valuemin="0" aria-valuemax="100"><div class="h-full bg-brand" :style="{ width: `${share.bar}%` }" /></div></div>
</template>

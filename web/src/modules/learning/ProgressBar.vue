<script setup lang="ts">
defineProps<{ value: number; label?: string }>()
</script>

<template>
  <div class="flex items-center gap-3">
    <div class="h-1.5 flex-1 overflow-hidden rounded-full bg-line" role="progressbar" :aria-label="label ?? 'Progress'" :aria-valuenow="value" aria-valuemin="0" aria-valuemax="100"><div class="h-full rounded-full" :class="value === 100 ? 'bg-success' : 'bg-brand'" :style="{ width: `${value}%` }" /></div>
    <span class="shrink-0 text-sm text-quiet tabular-nums">{{ value }}%</span>
  </div>
</template>

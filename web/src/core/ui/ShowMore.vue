<script setup lang="ts">
import { formatNumber } from '../format'

defineProps<{ left: number }>()
defineEmits<{ more: [] }>()
</script>

<template>
  <p v-if="left" class="flex flex-wrap items-center gap-x-3 gap-y-2 px-4 py-3 text-sm text-quiet print:hidden">
    <span aria-live="polite">{{ formatNumber(left) }} more {{ left === 1 ? 'row' : 'rows' }} not shown yet.</span>
    <UButton size="sm" color="neutral" variant="outline" icon="i-lucide-chevrons-down" @click="$emit('more')">Show more</UButton>
  </p>
</template>

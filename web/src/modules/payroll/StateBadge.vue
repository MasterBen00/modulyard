<script setup lang="ts">
import { states } from './payroll'

defineProps<{ state: string }>()
</script>

<template><UBadge :color="states[state]?.color ?? 'neutral'" variant="subtle" class="rounded-full">{{ states[state]?.title ?? state }}</UBadge></template>

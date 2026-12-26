<script setup lang="ts">
import { states } from './hr'

defineProps<{ state: string }>()
</script>

<template><UBadge :color="states[state]?.color ?? 'neutral'" variant="subtle" class="shrink-0 rounded-full">{{ states[state]?.title ?? state }}</UBadge></template>

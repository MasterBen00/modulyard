<script setup lang="ts">
import { COLOURS, DOTS } from './kit'

/** Green, amber or red, always with its word. */
defineProps<{ colour: string; short?: boolean }>()
</script>

<template><span class="inline-flex items-center gap-1.5 whitespace-nowrap"><span class="size-3 shrink-0 rounded-full" :class="DOTS[colour]" aria-hidden="true" /><span :class="short && 'sr-only'">{{ COLOURS[colour] }}</span></span></template>

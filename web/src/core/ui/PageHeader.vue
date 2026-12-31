<script setup lang="ts">
import { usePageTitle } from './title'

const props = defineProps<{ title: string; note?: string; back?: { to: string; title: string } }>()
usePageTitle(() => props.title)
</script>

<template>
  <div class="mb-6 flex flex-wrap items-end justify-between gap-x-4 gap-y-3">
    <div class="min-w-0">
      <RouterLink v-if="back" :to="back.to" class="mb-1.5 inline-flex items-center gap-1 text-sm text-quiet hover:text-ink"><UIcon name="i-lucide-arrow-left" class="size-4" />{{ back.title }}</RouterLink>
      <div class="flex flex-wrap items-center gap-x-3 gap-y-1"><h1 class="min-w-0 text-2xl font-semibold tracking-tight break-words">{{ title }}</h1><slot name="beside" /></div>
      <p v-if="note" class="mt-1 text-sm text-quiet">{{ note }}</p>
    </div>
    <div v-if="$slots.default" class="flex flex-wrap items-center gap-2"><slot /></div>
  </div>
</template>

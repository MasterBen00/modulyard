<script setup lang="ts">
import { formatDate } from '../../core/format'
import type { Treated } from './kit'

/** Medicines that were given, with the days until milk, eggs and meat may be used. */
defineProps<{ treatments: Treated[] }>()
</script>

<template>
  <ul class="divide-y divide-line"><li v-for="t in treatments" :key="t.id" class="py-2"><p class="flex justify-between gap-3"><RouterLink :to="`/r/farm.treatment/${t.id}`" class="link min-w-0 break-words">{{ t.product }}</RouterLink><span class="shrink-0 text-quiet">{{ formatDate(t.day) }}</span></p><p class="break-words">{{ [t.reason, t.dose].filter(Boolean).join(', ') }}</p><p v-if="t.milkFrom || t.meatFrom" class="text-quiet">{{ [t.milkFrom && `Milk and eggs from ${formatDate(t.milkFrom)}`, t.meatFrom && `meat from ${formatDate(t.meatFrom)}`].filter(Boolean).join(', ') }}</p></li></ul>
</template>

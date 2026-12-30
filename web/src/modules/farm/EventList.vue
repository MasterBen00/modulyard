<script setup lang="ts">
import { formatDate, formatNumber } from '../../core/format'
import { EVENTS, type Event } from './kit'

/** @param own on the page of one animal, where its tag says nothing new */
defineProps<{ events: Event[]; unit: string; own?: boolean }>()
</script>

<template>
  <ul class="divide-y divide-line"><li v-for="(e, i) in events" :key="i" class="py-2"><p class="flex justify-between gap-3"><span class="font-medium">{{ EVENTS[e.kind] }}{{ e.number !== null ? `: ${formatNumber(e.number)}${e.kind === 'WEIGHT' ? ` ${unit}` : ''}` : '' }}</span><span class="shrink-0 text-quiet">{{ formatDate(e.day) }}</span></p><p v-if="(e.animal && !own) || e.text" class="break-words">{{ [own ? null : e.animal, e.text].filter(Boolean).join(', ') }}</p><p v-if="e.person" class="text-quiet">{{ e.person }}</p></li></ul>
</template>

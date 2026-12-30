<script setup lang="ts">
import { formatMoment } from '../../core/format'
import type { Event } from './kit'

/** What happened and what was said, the newest first. `customer` turns the sides around. */
defineProps<{ events: Event[]; customer?: boolean }>()
</script>

<template>
  <ol class="max-h-96 space-y-2 overflow-y-auto" tabindex="0" aria-label="Everything that happened"><li v-for="e in events" :key="e.id">
    <p v-if="e.kind === 'STEP'" class="flex items-start gap-2"><UIcon name="i-lucide-circle-dot" class="mt-0.5 size-4 shrink-0 text-brand" /><span>{{ e.text }}<span class="block text-xs text-quiet">{{ formatMoment(e.at) }}{{ e.who ? `, ${e.who}` : '' }}</span></span></p>
    <div v-else class="rounded-lg p-3" :class="[e.kind === 'NOTE' ? 'border border-dashed border-line' : (e.kind === 'FROM') === !!customer ? 'ml-6 bg-brand/10' : 'mr-6 bg-canvas', e.fresh && 'border-l-4 border-l-(--ui-warning)']"><p class="break-words whitespace-pre-line">{{ e.text }}</p><p class="mt-1 text-xs text-quiet">{{ e.kind === 'FROM' ? (customer ? 'You' : 'Customer') : e.kind === 'NOTE' ? `Only for us, ${e.who ?? ''}` : customer ? 'We' : (e.who ?? 'We') }}, {{ formatMoment(e.at) }}</p></div>
  </li></ol>
</template>

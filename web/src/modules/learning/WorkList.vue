<script setup lang="ts">
import { formatMoment, formatNumber } from '../../core/format'
import { size } from './text'
import type { Work } from './types'

defineProps<{ works: Work[]; at: string }>()
const states = { WAITING: 'Waits for marking', PASSED: 'Passed', AGAIN: 'Has to be done again' }
</script>

<template>
  <ul class="space-y-3">
    <li v-for="w in works" :key="w.id" class="space-y-2 rounded-lg border border-line p-4 text-sm">
      <p class="flex flex-wrap justify-between gap-x-3"><span class="text-quiet">Handed in {{ formatMoment(w.handedInAt) }}</span><span class="font-medium" :class="{ 'text-success': w.state === 'PASSED', 'text-bad': w.state === 'AGAIN' }">{{ states[w.state] }}<template v-if="w.points">, {{ formatNumber(w.points) }} of {{ formatNumber(w.most) }} points</template></span></p>
      <p v-if="w.answer" class="whitespace-pre-wrap break-words">{{ w.answer }}</p>
      <ul v-if="w.files.length" class="space-y-1"><li v-for="f in w.files" :key="f.id"><a :href="at + f.id" target="_blank" class="link inline-flex max-w-full items-center gap-1.5"><UIcon name="i-lucide-paperclip" class="size-4 shrink-0" /><span class="min-w-0 break-words">{{ f.name }}</span></a><span class="text-quiet">, {{ size(f.size) }}</span></li></ul>
      <p v-if="w.feedback" class="border-l-2 border-line pl-3 whitespace-pre-wrap break-words"><span class="text-quiet">From the trainer: </span>{{ w.feedback }}</p>
    </li>
  </ul>
</template>

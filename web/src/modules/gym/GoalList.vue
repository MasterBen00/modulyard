<script setup lang="ts">
import { formatDate } from '../../core/format'
import { plain, reached, type Goal } from './kit'

defineProps<{ goals: Goal[]; links?: boolean }>()
</script>

<template>
  <ul class="space-y-3 text-sm">
    <li v-for="g in goals" :key="g.id">
      <div class="flex items-baseline justify-between gap-2"><RouterLink v-if="links" :to="`/r/gym.goal/${g.id}`" class="link min-w-0">{{ g.name }}</RouterLink><span v-else class="min-w-0 font-medium">{{ g.name }}</span>
        <span class="shrink-0 text-xs" :class="g.state === 'REACHED' ? 'text-success' : 'text-quiet'">{{ g.state === 'REACHED' ? 'Reached' : g.state === 'MISSED' ? 'Time is over' : g.until ? `until ${formatDate(g.until)}` : '' }}</span></div>
      <div v-if="reached(g) !== null" class="mt-1.5 h-2 overflow-hidden rounded-full bg-line" role="progressbar" :aria-label="g.name" :aria-valuenow="reached(g)!" aria-valuemin="0" aria-valuemax="100"><div class="h-full rounded-full" :class="g.state === 'REACHED' ? 'bg-success' : 'bg-brand'" :style="{ width: `${reached(g)}%` }" /></div>
      <p v-if="g.now !== null && g.target !== null" class="mt-1 text-xs text-quiet">{{ plain(g.now) }} now, from {{ plain(g.first) || '?' }} to {{ plain(g.target) }}</p>
    </li>
  </ul>
</template>

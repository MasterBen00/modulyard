<script setup lang="ts">
import { computed } from 'vue'
import { formatDate } from '../../core/format'
import { many, weeksOf } from './kit'

/** Twelve weeks of visits, one column a week. */
const props = defineProps<{ days: string[]; today: string }>()
const weeks = computed(() => weeksOf(props.days, props.today))
</script>

<template>
  <div class="flex gap-1" role="img" :aria-label="`${many(days.length, 'visit')} in twelve weeks`">
    <div v-for="(w, i) in weeks" :key="i" class="flex flex-1 flex-col gap-1"><span v-for="d in w" :key="d.date" class="aspect-square max-h-4 rounded-xs" :class="d.here ? 'bg-brand' : d.later ? 'border border-dashed border-line' : 'bg-line/60'" :title="`${formatDate(d.date)}${d.here ? ': was here' : ''}`" /></div>
  </div>
</template>

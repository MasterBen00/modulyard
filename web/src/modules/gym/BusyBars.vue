<script setup lang="ts">
import { computed } from 'vue'

/** An average day, hour by hour. Empty hours before and after are left out. */
const props = defineProps<{ hours: string[]; now: number }>()
const all = computed(() => props.hours.map(Number))
const most = computed(() => Math.max(...all.value))
const first = computed(() => all.value.findIndex((n) => n > 0))
const last = computed(() => all.value.findLastIndex((n) => n > 0))
const bars = computed(() => all.value.map((n, h) => ({ n, h })).slice(first.value, last.value + 1))
const busiest = computed(() => all.value.indexOf(most.value))
const at = (h: number) => `${String(h).padStart(2, '0')}:00`
</script>

<template>
  <figure v-if="most > 0"><figcaption class="text-xs text-quiet">Usually busiest at {{ at(busiest) }}</figcaption>
    <ol class="mt-2 flex h-20 items-end gap-0.5"><li v-for="b in bars" :key="b.h" class="group relative flex h-full flex-1 items-end" :aria-label="`${at(b.h)}: ${b.n} on average`"><span class="block w-full rounded-t-[4px]" :class="b.h === now ? 'bg-brand' : 'bg-brand/35 group-hover:bg-brand/60'" :style="{ height: `${Math.max(4, (b.n / most) * 100)}%` }" /><span class="pointer-events-none absolute -top-6 left-1/2 z-10 hidden -translate-x-1/2 rounded bg-(--ui-bg-inverted) px-1.5 py-0.5 text-xs whitespace-nowrap text-(--ui-text-inverted) group-hover:block">{{ at(b.h) }}: {{ b.n }}</span></li></ol>
    <div class="mt-1 flex justify-between text-xs text-quiet" aria-hidden="true"><span>{{ at(first) }}</span><span>{{ at(last + 1) }}</span></div></figure>
</template>

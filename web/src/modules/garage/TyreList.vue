<script setup lang="ts">
import { SEASONS, DOTS, type TyreSet } from './kit'

defineProps<{ tyres: TyreSet[] }>()
</script>

<template><ul class="divide-y divide-line"><li v-for="t in tyres" :key="t.id" class="flex justify-between gap-3 py-2"><span class="min-w-0"><RouterLink :to="`/r/garage.tyres/${t.id}`" class="link">{{ SEASONS[t.season] }}</RouterLink><span class="block break-words text-quiet">{{ [t.brand, t.size].filter(Boolean).join(', ') || t.number }}</span></span><span class="shrink-0 text-right">{{ t.state === 'STORED' ? (t.place ? `Here: ${t.place}` : 'Here, no place') : 'On the car' }}<span v-if="t.least" class="flex items-center justify-end gap-1.5 tabular-nums"><span class="size-2.5 rounded-full" :class="DOTS[t.colour ?? 'NONE']" aria-hidden="true" />{{ Number(t.least) }} mm</span></span></li></ul></template>

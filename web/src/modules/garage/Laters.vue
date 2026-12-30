<script setup lang="ts">
import { formatDate, formatMoney } from '../../core/format'
import Dot from './Dot.vue'
import type { Later } from './kit'

/** Work that the owner put off. */
defineProps<{ later: Later[] }>()
</script>

<template><ul class="divide-y divide-line"><li v-for="l in later" :key="l.id" class="flex justify-between gap-3 py-2"><span class="min-w-0"><RouterLink :to="`/r/garage.later/${l.id}`" class="link break-words">{{ l.text }}</RouterLink><span class="block text-quiet">{{ formatDate(l.foundOn) }}{{ l.told ? `. ${l.told}` : '' }}</span></span><span class="shrink-0 text-right"><Dot :colour="l.colour" /><span v-if="l.price" class="block tabular-nums">{{ formatMoney(l.price) }}</span></span></li></ul></template>

<script setup lang="ts">
import type { Piece } from './answer'
defineProps<{ of: Piece[] }>()
</script>

<template><template v-for="(p, i) in of" :key="i"><RouterLink v-if="p.to" :to="p.to" class="link" :class="p.bold && 'font-semibold'">{{ p.text }}</RouterLink><strong v-else-if="p.bold">{{ p.text }}</strong><template v-else>{{ p.text }}</template></template></template>

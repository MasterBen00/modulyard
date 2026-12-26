<script setup lang="ts">
import type { BagView } from './types'

defineProps<{ bags: BagView[]; way: 'from' | 'to'; empty: string }>()
const states = { OPEN: 'Being filled', CLOSED: 'Closed', ON_WAY: 'On the way', HERE: 'Arrived', EMPTY: 'Emptied', LOST: 'Missing' }
</script>

<template>
  <p v-if="!bags.length" class="mt-2 text-sm text-quiet">{{ empty }}</p>
  <ul v-else class="mt-2 divide-y divide-line text-sm">
    <li v-for="b in bags" :key="b.id" class="flex flex-wrap justify-between gap-x-3 py-2">
      <span><RouterLink :to="`/r/delivery.bag/${b.id}`" class="link tabular-nums">{{ b.number }}</RouterLink> {{ way }} {{ b[way] }}</span>
      <span class="text-quiet"><b v-if="b.late" class="font-medium text-bad">Not in the vehicle? </b>{{ states[b.state] }}, {{ b.parcels }} {{ b.parcels === 1 ? 'parcel' : 'parcels' }}</span>
    </li>
  </ul>
</template>

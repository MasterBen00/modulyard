<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'
import { STATES } from './kit'

defineProps<{ type: RecordType; record: Rec }>()
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="At the counter"><h2 class="font-semibold">{{ STATES[String(record.values.state)] }}</h2><UButton size="sm" icon="i-lucide-store" :to="`/pharmacy/bench/${record.id}`">Open it at the counter</UButton></section>
</template>

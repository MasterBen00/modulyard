<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'

defineProps<{ type: RecordType; record: Rec }>()
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="The drawing"><p v-if="record.values.state === 'REPLACED'" class="rounded-md bg-error/10 p-3 text-bad">A newer drawing replaced this one. Do not build from it.</p><UButton size="sm" icon="i-lucide-map-pin" :to="`/construction/drawing/${record.id}`">Open with its defects</UButton></section>
</template>

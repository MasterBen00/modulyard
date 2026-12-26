<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'

defineProps<{ type: RecordType; record: Rec }>()
</script>

<template>
  <section v-if="can('manufacturing.floor.create') && !record.values.supplierId && record.values.state !== 'CANCELLED'" class="panel p-4" aria-label="Work on it">
    <UButton color="neutral" variant="outline" icon="i-lucide-play" :to="`/manufacturing/floor/${record.id}`">Open on the floor</UButton>
  </section>
</template>

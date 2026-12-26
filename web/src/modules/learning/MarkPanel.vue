<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'

defineProps<{ type: RecordType; record: Rec }>()
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Answers">
    <h2 class="font-semibold">Answers</h2>
    <p v-if="record.values.state === 'OPEN'" class="text-quiet">You can look at the answers when they are submitted.</p>
    <UButton v-else :to="`/learning/marking/${type.key === 'learning.attempt' ? 'attempt' : 'assignment'}/${record.id}`" :color="record.values.state === 'WAITING' ? 'primary' : 'neutral'" :variant="record.values.state === 'WAITING' ? 'solid' : 'outline'" icon="i-lucide-pencil-line">{{ record.values.state === 'WAITING' ? 'Mark it' : 'Look at it' }}</UButton>
  </section>
</template>

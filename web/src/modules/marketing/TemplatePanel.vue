<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'

defineProps<{ type: RecordType; record: Rec }>()
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Email"><h2 class="font-semibold">Email</h2><p class="text-quiet">A campaign that starts from this template gets a copy, so later changes here do not change it.</p><UButton :to="`/marketing/design/template/${record.id}`" icon="i-lucide-pencil-ruler">Design the email</UButton></section>
</template>

<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'

defineProps<{ type: RecordType; record: Rec }>()
</script>

<template>
  <section v-if="['SENT', 'DONE'].includes(record.values.state as string) && can('purchasing.supplier_quote.view')" class="panel p-4" aria-label="Quotes">
    <UButton icon="i-lucide-columns-3" :to="`/purchasing/compare/${record.id}`">Compare the quotes</UButton>
  </section>
</template>

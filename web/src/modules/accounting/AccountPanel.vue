<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'

defineProps<{ type: RecordType; record: Rec }>()
</script>

<template>
  <section class="panel flex flex-wrap gap-2 p-4" aria-label="Open">
    <UButton v-if="can('accounting.reports.view')" color="neutral" variant="outline" icon="i-lucide-book-open" :to="`/reports/accounting.general_ledger?account=${record.id}`">See the ledger</UButton>
    <UButton v-if="record.values.kind === 'BANK' && can('accounting.bank.match')" color="neutral" variant="outline" icon="i-lucide-git-compare-arrows" :to="`/accounting/bank?account=${record.id}`">Match with the bank</UButton>
  </section>
</template>

<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'

defineProps<{ type: RecordType; record: Rec }>()
</script>

<template>
  <section v-if="can('hr.salary.view') && record.values.state === 'OPEN'" class="panel p-5 text-sm" aria-label="Raises">
    <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-lock" class="size-4 text-quiet" />Raises</h2>
    <p class="mt-2 text-quiet">Plan the new pay of everybody next to their pay band and the budget. Nothing changes until the new contracts are made.</p>
    <UButton class="mt-3" :to="`/hr/pay-plan/${record.id}`">Plan the raises</UButton>
  </section>
</template>

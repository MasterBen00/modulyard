<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'

defineProps<{ type: RecordType; record: Rec }>()
</script>

<template>
  <section v-if="can('construction.defect.view')" class="panel p-4 text-sm" aria-label="Building site"><h2 class="font-semibold">Building site</h2><p class="mt-2 flex flex-wrap gap-2"><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-construction" :to="`/construction/site/${record.id}`">Open the site</UButton><UButton v-if="can('construction.money.see')" size="sm" color="neutral" variant="outline" icon="i-lucide-scale" :to="`/construction/cost/${record.id}`">Budget and cost</UButton></p></section>
</template>

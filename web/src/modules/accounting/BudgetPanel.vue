<script setup lang="ts">
import { computed } from 'vue'
import { today } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'

const props = defineProps<{ type: RecordType; record: Rec }>()
const link = computed(() => ({ path: '/reports/accounting.budget', query: { budget: props.record.id, on: today() } }))
</script>

<template>
  <section v-if="can('accounting.reports.view')" class="panel p-4 text-sm" aria-label="Budget and actual">
    <p class="mb-3 text-quiet">See what was planned until today beside what really happened.</p>
    <UButton :to="link" icon="i-lucide-chart-no-axes-column">Budget and actual</UButton>
  </section>
</template>

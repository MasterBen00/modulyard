<script setup lang="ts">
import { computed } from 'vue'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'

const props = defineProps<{ type: RecordType; record: Rec }>()
const open = computed(() => ['WAITING', 'READY', 'COUNTING'].includes(props.record.values.state as string) && !props.record.archived)
</script>

<template>
  <section v-if="open && can('inventory.stock.view')" class="panel flex flex-wrap gap-2 p-4" aria-label="Work on it">
    <UButton v-if="type.canEdit" color="neutral" variant="outline" icon="i-lucide-scan-barcode" :to="`/inventory/scan/${type.key}/${record.id}`">Scan the goods</UButton>
    <UButton v-if="type.key === 'inventory.delivery'" color="neutral" variant="outline" icon="i-lucide-list-checks" :to="`/reports/inventory.pick_list?delivery=${record.id}`">Pick list</UButton>
  </section>
</template>

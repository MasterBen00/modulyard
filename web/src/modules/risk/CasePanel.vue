<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'
import ActionsBox from './ActionsBox.vue'
import ProofPanel from './ProofPanel.vue'

defineProps<{ type: RecordType; record: Rec }>()
</script>

<template><ActionsBox :type :record :name="String(record.values.title ?? record.values.name)" :closed="record.values.state === 'CLOSED'" /><ProofPanel :type :record /></template>

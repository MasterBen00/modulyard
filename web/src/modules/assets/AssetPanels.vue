<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'
import CarePanel from './CarePanel.vue'
import HoldingPanel from './HoldingPanel.vue'
import ValuePanel from './ValuePanel.vue'

defineProps<{ type: RecordType; record: Rec }>()
</script>

<template><HoldingPanel :type :record /><CarePanel :type :record /><ValuePanel :type :record /></template>

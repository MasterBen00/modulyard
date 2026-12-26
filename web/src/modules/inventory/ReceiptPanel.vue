<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'
import OnwardPanel from './OnwardPanel.vue'
import WorkPanel from './WorkPanel.vue'

defineProps<{ type: RecordType; record: Rec }>()
</script>

<template>
  <WorkPanel :type :record />
  <OnwardPanel :type :record />
</template>

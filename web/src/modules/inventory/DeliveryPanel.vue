<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'
import PackagesPanel from './PackagesPanel.vue'
import WorkPanel from './WorkPanel.vue'

defineProps<{ type: RecordType; record: Rec }>()
</script>

<template>
  <WorkPanel :type :record />
  <PackagesPanel :type :record />
</template>

<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'
import RequestView from './RequestView.vue'

defineProps<{ type: RecordType; record: Rec }>()
</script>

<template><RequestView :key="record.id" :type="type.key" :id="record.id" /></template>

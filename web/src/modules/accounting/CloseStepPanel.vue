<script setup lang="ts">
import { today } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import CloseChecklist from './CloseChecklist.vue'

defineProps<{ type: RecordType; record: Rec }>()
const [year, month] = today().split('-').map(Number) as [number, number]
const months = [1, 2].map((back) => new Date(Date.UTC(year, month - 1 - back, 1)))
const title = (m: Date) => new Intl.DateTimeFormat('en-GB', { month: 'long', year: 'numeric', timeZone: 'UTC' }).format(m)
</script>

<template>
  <CloseChecklist v-for="m in months" :key="m.toISOString()" :month="m.toISOString().slice(0, 7)" :title="title(m)" :only="record.id" />
</template>

<script setup lang="ts">
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { formatDate } from '../../core/format'

defineProps<{ type: RecordType; record: Rec }>()
</script>

<template><section v-if="record.values.state === 'OPEN'" class="panel space-y-2 p-4 text-sm" aria-label="Next"><h2 class="font-semibold">Next</h2><p>{{ record.values.remindOn ? `The owner gets a letter from ${formatDate(record.values.remindOn as string)}, unless the car is here.` : 'The owner is not asked again. It shows at the next visit.' }}</p><UButton v-if="can('repairs.job.create')" size="sm" color="neutral" variant="outline" :to="newWith('repairs.job', { deviceId: record.values.deviceId, problem: record.values.name }, { deviceId: record.labels.deviceId ?? '' })">Make a visit for it</UButton></section></template>

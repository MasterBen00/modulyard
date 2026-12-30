<script setup lang="ts">
import { useRouter } from 'vue-router'
import { post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'

/** The way from the thing of a customer to its car file. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const router = useRouter()
const may = ['garage.plan.work', 'garage.floor.work', 'garage.desk.work'].some(can) && !!props.record.values.plate
const open = () => attempt(async () => { const { id } = await post<{ id: string }>(`/api/garage/files/${props.record.id}`); await router.push(`/r/garage.vehicle/${id}`) })
</script>

<template><section v-if="may" class="panel flex items-center justify-between gap-3 p-4 text-sm" aria-label="Car file"><div><h2 class="font-semibold">Car file</h2><p class="text-quiet">Inspections, tyres and what was put off.</p></div><UButton size="sm" color="neutral" variant="outline" @click="open">Open</UButton></section></template>

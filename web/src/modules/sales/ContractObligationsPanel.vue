<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { post } from '../../core/api'
import { formatDate, today } from '../../core/format'
import { listWith } from '../../core/records/address'
import { newWith, type Rec } from '../../core/records/types'
import { can } from '../../core/session'

const props = defineProps<{ record: Rec }>()
const type = 'sales.contract_obligation'
const filters = computed(() => [{ field: 'contractId', operator: 'is', value: props.record.id }])
const { data, error } = useQuery({
  queryKey: computed(() => ['list', type, props.record.id, 'obligations']),
  enabled: computed(() => can(`${type}.view`)),
  queryFn: () => post<{ rows: Rec[]; total: number }>(`/api/records/${type}/find`, { filters: filters.value, sort: 'dueOn', size: 10 }),
  retry: false,
})
</script>

<template>
  <section v-if="can(`${type}.view`)" class="panel space-y-3 p-4 text-sm" aria-label="Contract obligations">
    <h2 class="font-semibold">Contract obligations</h2>
    <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
    <ul v-else-if="data?.rows.length" class="divide-y divide-line">
      <li v-for="o in data.rows" :key="o.id" class="flex flex-wrap items-center justify-between gap-x-3 gap-y-1 py-2">
        <RouterLink class="link min-w-0 break-words" :to="`/r/${type}/${o.id}`">{{ o.values.name }}</RouterLink>
        <span v-if="o.values.completedAt">Completed {{ formatDate(String(o.values.completedAt).slice(0, 10)) }}</span>
        <span v-else :class="String(o.values.dueOn) < today() ? 'text-bad' : 'text-quiet'">Due {{ formatDate(String(o.values.dueOn)) }}</span>
      </li>
    </ul>
    <p v-else-if="data" class="text-quiet">No obligations have been recorded.</p>
    <div class="flex flex-wrap items-center gap-3">
      <UButton v-if="can(`${type}.create`) && !record.archived" size="sm" color="neutral" variant="outline"
        :to="newWith(type, { contractId: record.id }, { contractId: String(record.values.name) })">Add obligation</UButton>
      <RouterLink v-if="data && data.total > data.rows.length" class="link" :to="listWith(type, filters)">See all obligations</RouterLink>
    </div>
  </section>
</template>

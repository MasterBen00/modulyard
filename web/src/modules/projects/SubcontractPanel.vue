<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { get } from '../../core/api'
import { formatMoney } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import OrderDocumentsPanel from '../accounting/OrderDocumentsPanel.vue'
import HeldMoney from './HeldMoney.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
const router = useRouter()
const client = useQueryClient()
interface View { done: string; billed: string; waiting: string; toBill: string; held: { held: string; waiting: string } }
const { data } = useQuery({ queryKey: computed(() => ['list', 'subcontract', props.record.id, props.record.version]), queryFn: () => get<View>(`/api/projects/subcontracts/${props.record.id}`) })
async function open(id: string) {
  await client.invalidateQueries({ queryKey: ['list'] })
  await router.push(`/r/accounting.bill/${id}`)
}
</script>

<template>
  <template v-if="data">
    <HeldMoney title="Done, without a bill" :amount="Number(data.toBill)" :held="data.held" who="You hold back" :until="(record.values.holdUntil as string | null)" :base="`/api/projects/subcontracts/${record.id}`" bill="bill" button="Make bill" :may="can('projects.project.bill') && !record.archived" @made="open" />
    <section class="panel p-4 text-sm" aria-label="So far"><dl class="space-y-1.5 tabular-nums">
      <div class="flex justify-between gap-3"><dt class="text-quiet">Agreed</dt><dd>{{ formatMoney(record.values.total as string) }}</dd></div>
      <div class="flex justify-between gap-3"><dt class="text-quiet">Done so far</dt><dd>{{ formatMoney(data.done) }}</dd></div>
      <div class="flex justify-between gap-3"><dt class="text-quiet">Billed</dt><dd>{{ formatMoney(data.billed) }}</dd></div>
      <div v-if="Number(data.waiting)" class="flex justify-between gap-3"><dt class="text-quiet">In a draft bill</dt><dd>{{ formatMoney(data.waiting) }}</dd></div>
    </dl><p class="mt-3 text-quiet">Change "Done so far" in the lines as the work goes on.</p></section>
  </template>
  <OrderDocumentsPanel :type :record />
</template>

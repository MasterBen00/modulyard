<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt, toast } from '../../core/ui/toast'
import RunningBill from '../accounting/RunningBill.vue'
import { many } from './kit'

const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
async function charge() { if (await attempt(async () => { const n = await post<{ count: number }>(`/api/school/fees/${props.record.id}`); toast(n.count ? `${many(n.count, 'fee')} on the bill` : 'Everything until today is on the bill already') })) await client.invalidateQueries() }
</script>

<template>
  <section v-if="can('school.money.record')" class="panel p-4 text-sm" aria-label="Fees"><h2 class="font-semibold">Fees</h2><p class="mt-1 text-quiet">Puts everything on the bill that the fee plan asks for until today. Nothing is charged twice.</p><UButton class="mt-3" size="sm" color="neutral" variant="outline" @click="charge">Charge fees until today</UButton></section>
  <RunningBill type="school.enrolment" :id="record.id" empty="Fees appear here once they are charged." />
</template>

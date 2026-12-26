<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'

/** Prints a cheque on the leaf of the bank, or tries a cheque paper out. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const isPaper = computed(() => props.type.key === 'accounting.cheque_paper')
const open = computed(() => !isPaper.value && can('accounting.cheque_out.post') && ['DRAFT', 'WAITING'].includes(props.record.values.state as string))
const { data } = useQuery({ queryKey: computed(() => ['accounting', 'cheque', props.record.id, props.record.version]), queryFn: () => get<{ paperId: string | null; payee: string; words: string }>(`/api/accounting/cheques/${props.record.id}/paper`), enabled: open })
const setUp = computed(() => newWith('accounting.cheque_paper', { name: `Cheques of ${props.record.labels.bankId ?? 'this bank'}`, bankId: props.record.values.bankId }, { bankId: props.record.labels.bankId as string }))
</script>

<template>
  <section v-if="isPaper" class="panel space-y-3 p-4 text-sm" aria-label="Try it out">
    <h2 class="font-semibold">Try it out</h2>
    <p class="text-quiet">Print the test on plain paper at its real size (100%, not "fit to page") and hold it against a cheque in front of a window. Change the numbers until everything sits in its place. They are in millimetres.</p>
    <UButton color="neutral" variant="outline" size="sm" :href="`/api/accounting/cheque-papers/${record.id}/try`" target="_blank" external>Print a test</UButton>
  </section>
  <section v-else-if="open && data" class="panel space-y-3 p-4 text-sm" aria-label="Print the cheque">
    <h2 class="font-semibold">Print the cheque</h2>
    <p class="break-words">{{ data.payee }}<br /><span class="text-quiet">{{ data.words }}</span></p>
    <UButton v-if="data.paperId" color="neutral" variant="outline" size="sm" :href="`/api/accounting/cheques/${record.id}/print`" target="_blank" external>Print on cheque paper</UButton>
    <p v-else class="text-quiet">This bank account has no cheque paper yet. <RouterLink v-if="can('accounting.cheque_paper.create')" :to="setUp" class="link">Set it up</RouterLink></p>
  </section>
</template>

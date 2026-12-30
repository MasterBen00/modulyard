<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, today } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import LawForm from './LawForm.vue'
import { shift, words, type Amount } from './office'

interface Comparison { monthEnd: string; statement: Amount; ledger: Amount; liability: Amount; matters: Amount; bankDifference: Amount; matterDifference: Amount; liabilityDifference: Amount; note: string | null }
const path = '/api/law/reconciliation'
const { data, error, refetch } = useQuery({ queryKey: ['law', 'comparison'], queryFn: () => get<Comparison[]>(path), retry: false })
const previous = shift(today().slice(0, 7) + '-01', -1)
const difference = (row: Comparison) => Number(row.bankDifference) !== 0 || Number(row.matterDifference) !== 0 || Number(row.liabilityDifference) !== 0
</script>
<template>
  <div class="max-w-3xl space-y-4">
    <PageHeader title="Compare client money" />
    <p v-if="error" class="text-bad" role="alert">{{ error.message }}</p>
    <section v-else class="panel space-y-3 p-4 sm:p-5" aria-label="Compare with bank">
      <p class="text-sm text-quiet">Use the closing balance from the client money bank statement.</p>
      <LawForm label="Compare and save" :initial="{ monthEnd: previous }" :fields="[{ key: 'monthEnd', label: 'Last day of the month', type: 'date', required: true }, { key: 'statement', label: 'Bank statement balance', type: 'money', required: true }, { key: 'note', label: 'Notes on differences', type: 'area' }]" :save="async (v) => { await post(path, { monthEnd: words(v.monthEnd), statement: words(v.statement), note: words(v.note) }); await refetch() }" />
    </section>
    <article v-for="row in data" :key="row.monthEnd" class="panel space-y-2 p-4 sm:p-5">
      <h2 class="font-semibold">{{ formatDate(row.monthEnd) }}</h2>
      <dl class="grid grid-cols-2 gap-x-2 gap-y-1 text-sm">
        <dt>Bank statement</dt><dd class="text-right">{{ formatMoney(row.statement) }}</dd>
        <dt>Ledger bank account</dt><dd class="text-right">{{ formatMoney(row.ledger) }}</dd>
        <dt>Ledger client money owed</dt><dd class="text-right">{{ formatMoney(row.liability) }}</dd>
        <dt>Total held for matters</dt><dd class="text-right">{{ formatMoney(row.matters) }}</dd>
        <dt>Bank difference</dt><dd class="text-right" :class="Number(row.bankDifference) ? 'text-warning' : ''">{{ formatMoney(row.bankDifference) }}</dd>
        <dt>Bank ledger less matter balances</dt><dd class="text-right" :class="Number(row.matterDifference) ? 'text-warning' : ''">{{ formatMoney(row.matterDifference) }}</dd>
        <dt>Money owed less matter balances</dt><dd class="text-right" :class="Number(row.liabilityDifference) ? 'text-warning' : ''">{{ formatMoney(row.liabilityDifference) }}</dd>
      </dl>
      <p :class="difference(row) ? 'text-warning' : 'text-success'">{{ difference(row) ? 'There is a difference to review.' : 'The balances agree.' }}</p><p v-if="row.note" class="text-sm text-quiet wrap-anywhere">{{ row.note }}</p>
    </article>
  </div>
</template>

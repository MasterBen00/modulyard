<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatNumber } from '../../core/format'
import type { Rec } from '../../core/records/types'
import { can } from '../../core/session'

/** To type or upload at the bank: whom this run pays, and to which approved account. */
interface Line { contactId: string; contact: string; amount: string; account: { name: string; number: string; bank: string; branch: string | null; bankCode: string | null } | null }
const props = defineProps<{ record: Rec }>()
const base = computed(() => `/api/accounting/payment-runs/${props.record.id}/bank-list`)
const { data } = useQuery({ queryKey: computed(() => ['accounting', 'bank-list', props.record.id, props.record.version]), queryFn: () => get<{ number: string; seesAccounts: boolean; lines: Line[] }>(base.value) })
const missing = computed(() => data.value?.lines.filter((l) => !l.account).length ?? 0)
</script>

<template>
  <section v-if="data?.lines.length" class="panel p-4 text-sm" aria-label="Bank list">
    <h2 class="font-semibold">List for the bank</h2>
    <ul class="mt-2 divide-y divide-line">
      <li v-for="l in data.lines" :key="l.contactId" class="py-2">
        <p class="flex justify-between gap-3"><span class="min-w-0 truncate font-medium">{{ l.contact }}</span><span class="shrink-0 tabular-nums">{{ formatNumber(l.amount, 2) }}</span></p>
        <p v-if="l.account" class="break-words text-quiet">{{ l.account.name }}, {{ l.account.number }}, {{ [l.account.bank, l.account.branch, l.account.bankCode].filter(Boolean).join(', ') }}</p>
        <p v-else-if="data.seesAccounts" class="text-bad">No approved bank account</p>
      </li>
    </ul>
    <p v-if="!data.seesAccounts" class="mt-2 text-quiet">You have no right to see bank accounts.</p>
    <template v-else>
      <p v-if="missing" class="mt-2 text-quiet">{{ missing === 1 ? 'One contact is' : `${missing} contacts are` }} not in the file, because their bank account is not approved.</p>
      <div class="mt-3 flex flex-wrap gap-2">
        <UButton v-if="missing < data.lines.length" color="neutral" variant="outline" icon="i-lucide-download" external :to="`${base}.csv`">Download</UButton>
        <UButton v-if="missing && can('contacts.bank_account.create')" color="neutral" variant="outline" to="/r/contacts.bank_account/new">Add a bank account</UButton>
      </div>
    </template>
  </section>
</template>

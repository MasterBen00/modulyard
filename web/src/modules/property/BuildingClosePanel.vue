<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, formatMoment, today } from '../../core/format'
import type { Rec } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt, toast } from '../../core/ui/toast'

interface Rent { invoice: string; number: string; unit: string; name: string; billed: string; collected: string; unpaid: string }
interface Deposit { lease: string; number: string; opening: string; received: string; returned: string; kept: string; closing: string }
interface Cost { id: string; name: string; split: string }
interface Payout { owner: string; name: string; collected: string; repairs: string; fee: string; payable: string }
interface Close {
  feePercent: string; canPrepare: boolean; canApprove: boolean; preparedBy: string | null; preparedAt: string | null
  approvedBy: string | null; approvedAt: string | null
  snapshot: { rent: Rent[]; deposits: Deposit[]; costs: Cost[]; payouts: Payout[] }
}

const props = defineProps<{ record: Rec }>()
const selectedMonth = new Date(`${today().slice(0, 7)}-01T00:00:00Z`)
selectedMonth.setUTCMonth(selectedMonth.getUTCMonth() - 1)
const month = ref(selectedMonth.toISOString().slice(0, 7))
const feePercent = ref('0')
const busy = ref(false)
const path = computed(() => `/api/property/buildings/${props.record.id}/close`)
const { data, error, refetch, isFetching } = useQuery({
  queryKey: computed(() => ['property', 'building-close', props.record.id, month.value]),
  queryFn: () => get<Close>(`${path.value}?month=${month.value}-01`),
  enabled: computed(() => can('property.close.view') && /^\d{4}-\d{2}$/.test(month.value)),
  retry: false,
})
watch(data, (close) => { if (close) feePercent.value = String(close.feePercent) })
const sum = <T,>(rows: T[], amount: (row: T) => string) => formatMoney(rows.reduce((total, row) => total + Number(amount(row)), 0))

async function save(approve: boolean) {
  busy.value = true
  await attempt(async () => {
    const day = `${month.value}-01`
    if (approve) {
      await post(`${path.value}/approve`, { month: day, preparedAt: data.value?.preparedAt })
      toast('Building close approved')
    } else {
      await post(path.value, { month: day, feePercent: feePercent.value })
      toast('Building close prepared')
    }
    await refetch()
  })
  busy.value = false
}
</script>

<template>
  <section v-if="can('property.close.view')" class="panel min-w-0 space-y-4 p-4 text-sm" aria-label="Building close">
    <h2 class="font-semibold">Building close</h2>
    <div class="flex flex-wrap items-end gap-3">
      <label class="grid gap-1">Month <UInput v-model="month" type="month" :max="today().slice(0, 7)" :disabled="busy" /></label>
      <UButton color="neutral" variant="outline" :loading="isFetching" :disabled="busy || !month" @click="refetch()">Reload figures</UButton>
    </div>
    <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
    <template v-else-if="data">
      <p v-if="data.approvedAt" role="status">Approved by {{ data.approvedBy }} · {{ formatMoment(data.approvedAt) }}</p>
      <p v-if="data.preparedAt">Prepared by {{ data.preparedBy }} · {{ formatMoment(data.preparedAt) }}</p>
      <p v-else class="text-quiet">Preview for {{ formatDate(`${month}-01`) }}. Unpaid rent includes earlier invoices open at month end.</p>
      <dl class="grid grid-cols-[repeat(auto-fit,minmax(8rem,1fr))] gap-3 tabular-nums">
        <div><dt class="text-quiet">Rent invoiced</dt><dd>{{ sum(data.snapshot.rent, (r) => r.billed) }}</dd></div>
        <div><dt class="text-quiet">Rent collected</dt><dd>{{ sum(data.snapshot.rent, (r) => r.collected) }}</dd></div>
        <div><dt class="text-quiet">Unpaid rent</dt><dd>{{ sum(data.snapshot.rent, (r) => r.unpaid) }}</dd></div>
        <div><dt class="text-quiet">Opening deposits</dt><dd>{{ sum(data.snapshot.deposits, (d) => d.opening) }}</dd></div>
        <div><dt class="text-quiet">Deposits received</dt><dd>{{ sum(data.snapshot.deposits, (d) => d.received) }}</dd></div>
        <div><dt class="text-quiet">Deposits returned</dt><dd>{{ sum(data.snapshot.deposits, (d) => d.returned) }}</dd></div>
        <div><dt class="text-quiet">Deposits kept</dt><dd>{{ sum(data.snapshot.deposits, (d) => d.kept) }}</dd></div>
        <div><dt class="text-quiet">Closing deposits</dt><dd>{{ sum(data.snapshot.deposits, (d) => d.closing) }}</dd></div>
        <div><dt class="text-quiet">Shared costs charged</dt><dd>{{ sum(data.snapshot.costs, (c) => c.split) }}</dd></div>
      </dl>
      <details v-if="data.snapshot.rent.length" class="border-t border-line pt-3">
        <summary class="link cursor-pointer">Rent invoices</summary>
        <ul class="mt-2 divide-y divide-line">
          <li v-for="r in data.snapshot.rent" :key="`${r.invoice}-${r.unit}`" class="py-2">
            <RouterLink v-if="can('accounting.invoice.view')" class="link" :to="`/r/accounting.invoice/${r.invoice}`">{{ r.number }}</RouterLink>
            <span v-else>{{ r.number }}</span> · {{ r.name }}
            <p class="text-quiet">{{ formatMoney(r.billed) }} invoiced · {{ formatMoney(r.collected) }} collected · {{ formatMoney(r.unpaid) }} unpaid</p>
          </li>
        </ul>
      </details>
      <details v-if="data.snapshot.deposits.length" class="border-t border-line pt-3">
        <summary class="link cursor-pointer">Deposits by lease</summary>
        <ul class="mt-2 divide-y divide-line">
          <li v-for="d in data.snapshot.deposits" :key="d.lease" class="py-2">
            <RouterLink v-if="can('property.lease.view')" class="link" :to="`/r/property.lease/${d.lease}`">{{ d.number }}</RouterLink>
            <span v-else>{{ d.number }}</span>
            <p class="text-quiet">{{ formatMoney(d.opening) }} opening · {{ formatMoney(d.received) }} received · {{ formatMoney(d.returned) }} returned · {{ formatMoney(d.kept) }} kept · {{ formatMoney(d.closing) }} closing</p>
          </li>
        </ul>
      </details>
      <details v-if="data.snapshot.costs.length" class="border-t border-line pt-3">
        <summary class="link cursor-pointer">Shared cost breakdown</summary>
        <ul class="mt-2 divide-y divide-line">
          <li v-for="c in data.snapshot.costs" :key="c.id" class="flex justify-between gap-3 py-2">
            <RouterLink v-if="can('property.cost.view')" class="link" :to="`/r/property.cost/${c.id}`">{{ c.name }}</RouterLink>
            <span v-else>{{ c.name }}</span><span class="tabular-nums">{{ formatMoney(c.split) }}</span>
          </li>
        </ul>
      </details>
      <div v-if="data.snapshot.payouts.length" class="border-t border-line pt-3">
        <h3 class="font-medium">Owner payouts</h3>
        <ul class="mt-2 divide-y divide-line">
          <li v-for="p in data.snapshot.payouts" :key="p.owner" class="py-2">
            <p class="flex justify-between gap-3"><span>{{ p.name }}</span><span class="tabular-nums">{{ formatMoney(p.payable) }}</span></p>
            <p class="text-quiet">{{ formatMoney(p.collected) }} collected · {{ formatMoney(p.repairs) }} repairs · {{ formatMoney(p.fee) }} fee</p>
          </li>
        </ul>
      </div>
      <form v-if="data.canPrepare" class="flex flex-wrap items-end gap-3" @submit.prevent="save(false)">
        <label class="grid gap-1">Management fee (%) <UInput v-model="feePercent" type="number" min="0" max="100" step="0.0001" required :disabled="busy" /></label>
        <UButton type="submit" :loading="busy" :disabled="isFetching">{{ data.preparedAt ? 'Refresh prepared close' : 'Prepare close' }}</UButton>
      </form>
      <UButton v-if="data.canApprove" :loading="busy" :disabled="isFetching" @click="save(true)">Approve close and payouts</UButton>
    </template>
  </section>
</template>

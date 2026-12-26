<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt, toast } from '../../core/ui/toast'
import PayDialog from './PayDialog.vue'
import { useRefresh, type Account, type Late, type Ready } from './kit'

/** Every charge without an invoice, one row for each tenant or owner, and what is overdue. */
const refresh = useRefresh()
const { data, error } = useQuery({ queryKey: ['property', 'bills'], queryFn: () => get<{ ready: Ready[]; late: Late[]; accounts: Account[]; automatic: boolean; email: boolean }>('/api/property/bills') })
const key = (r: Ready) => [r.contact, r.lease, r.unit].join()
const left = ref(new Set<string>())
// A sum of zero needs no invoice. It waits for the next charge.
const ready = computed(() => (data.value?.ready ?? []).filter((r) => Number(r.amount)))
const chosen = computed(() => ready.value.filter((r) => !left.value.has(key(r))))
const total = computed(() => chosen.value.reduce((a, r) => a + Number(r.amount), 0))
const late = computed(() => (data.value?.late ?? []).reduce((a, l) => a + Number(l.balance), 0))
const every = computed({ get: () => ready.value.length > 0 && chosen.value.length === ready.value.length, set: (on) => (left.value = new Set(on ? [] : ready.value.map(key))) })
const paying = ref<Late | null>(null)
const busy = ref('')
function flip(r: Ready) {
  const next = new Set(left.value)
  if (!next.delete(key(r))) next.add(key(r))
  left.value = next
}
async function make(send: boolean) {
  busy.value = send ? 'post' : 'draft'
  await attempt(async () => {
    const { count } = await post<{ count: number }>('/api/property/bills', { post: send, picks: chosen.value.map(({ contact, lease, unit }) => ({ contact, lease, unit })) })
    toast(`${count} ${count === 1 ? 'invoice' : 'invoices'} ${send ? 'posted' : 'started'}`)
  })
  await refresh()
  busy.value = ''
}
async function charge() {
  busy.value = 'charge'
  if (await attempt(() => post('/api/property/bills/charge'))) toast('Every period that has begun is charged')
  await refresh()
  busy.value = ''
}
</script>

<template>
  <PageHeader title="Rent and bills" :note="data?.automatic ? 'Invoices are made each morning. Here you can make them now.' : 'Rent is charged each morning. Check it here, and make the invoices.'"><UButton color="neutral" variant="outline" icon="i-lucide-refresh-cw" :loading="busy === 'charge'" @click="charge">Charge rent now</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-64 rounded-xl" aria-label="Loading" />
  <template v-else>
    <section class="panel mb-6" aria-label="To invoice">
      <div class="flex flex-wrap items-center justify-between gap-3 p-4"><h2 class="font-semibold">To invoice <span class="font-normal text-quiet tabular-nums">{{ formatMoney(total) }}</span></h2>
        <div v-if="ready.length" class="flex flex-wrap gap-2"><UButton color="neutral" variant="outline" :disabled="!chosen.length" :loading="busy === 'draft'" @click="make(false)">Make drafts</UButton><UButton icon="i-lucide-receipt-text" :disabled="!chosen.length" :loading="busy === 'post'" @click="make(true)">{{ data.email ? 'Post and email' : 'Post' }}</UButton></div></div>
      <p v-if="!ready.length" class="border-t border-line p-8 text-center text-sm text-quiet">Everything that was charged is on an invoice.</p>
      <div v-else class="overflow-x-auto border-t border-line">
        <table class="table">
          <thead><tr><th class="w-0 pr-0"><input v-model="every" type="checkbox" class="size-4 accent-(--ui-primary)" aria-label="Choose all" /></th><th>Who pays</th><th>Place</th><th>Since</th><th class="text-right">Amount</th></tr></thead>
          <tbody><tr v-for="r in ready" :key="key(r)"><td class="w-0 pr-0"><input type="checkbox" class="size-4 accent-(--ui-primary)" :checked="!left.has(key(r))" :aria-label="`Choose ${r.name}, ${r.place}`" @change="flip(r)" /></td><td><RouterLink class="link" :to="r.lease ? `/r/property.lease/${r.lease}` : `/r/contacts.contact/${r.contact}`">{{ r.name }}</RouterLink></td><td>{{ r.place }}</td><td class="whitespace-nowrap">{{ formatDate(r.from) }}</td><td class="text-right whitespace-nowrap tabular-nums">{{ formatMoney(r.amount) }}<span v-if="Number(r.amount) < 0" class="block text-xs text-quiet">Credit note</span></td></tr></tbody>
        </table>
      </div>
    </section>
    <section class="panel" aria-label="Overdue">
      <h2 class="p-4 font-semibold">Overdue <span class="font-normal text-quiet tabular-nums">{{ formatMoney(late) }}</span></h2>
      <p v-if="!data.late.length" class="border-t border-line p-8 text-center text-sm text-quiet">Nobody is late.</p>
      <div v-else class="overflow-x-auto border-t border-line">
        <table class="table">
          <thead><tr><th>Who pays</th><th>Place</th><th>Invoice</th><th>Pay by</th><th class="text-right">Open</th><th v-if="data.accounts.length"><span class="sr-only">Payment</span></th></tr></thead>
          <tbody><tr v-for="l in data.late" :key="l.invoice"><td><RouterLink class="link" :to="l.lease ? `/r/property.lease/${l.lease}` : `/r/contacts.contact/${l.contact}`">{{ l.name }}</RouterLink></td><td>{{ l.place }}</td><td><component :is="can('accounting.invoice.view') ? 'RouterLink' : 'span'" :to="`/r/accounting.invoice/${l.invoice}`" :class="can('accounting.invoice.view') && 'link'">{{ l.number }}</component></td><td class="whitespace-nowrap">{{ formatDate(l.dueOn) }}</td><td class="text-right whitespace-nowrap tabular-nums">{{ formatMoney(l.balance) }}</td><td v-if="data.accounts.length" class="text-right"><button type="button" class="link" :aria-label="`Record payment of ${l.name}`" @click="paying = l">Paid</button></td></tr></tbody>
        </table>
      </div>
    </section>
    <PayDialog v-if="paying" :late="paying" :accounts="data.accounts" @close="paying = null" />
  </template>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import { can } from '../../core/session'
import { useForm } from '../../core/ui/form'
import LawForm from './LawForm.vue'
import { MOVES, newKey, options, STATES, words, type MatterProps } from './office'

const props = defineProps<MatterProps & { trust: boolean }>()
const form = useForm()
const kind = ref('RECEIPT')
let trustKey = newKey()
let billKey = newKey()
const due = computed(() => props.data.bills.filter((b) => b.state === 'ISSUED' && Number(b.balance) > 0).map((b) => ({ id: b.id, name: `${b.number} · ${formatMoney(b.balance, props.data.currency)}` })))
const reversible = computed(() => props.data.trust.filter((t) => t.postedOn && t.kind !== 'CORRECTION' && !props.data.trust.some((r) => r.reversesId === t.id && !r.rejectedAt))
  .map((t) => ({ id: t.id, name: `${t.number} · ${formatMoney(t.amount, props.data.currency)}` })))
const moveFields = computed(() => [
  ...(kind.value === 'CORRECTION' ? [{ key: 'reversesId', label: 'Movement to correct', options: reversible.value, required: true }] : [{ key: 'amount', label: 'Amount', type: 'money', required: true }]),
  ...(kind.value === 'BILL' ? [{ key: 'billId', label: 'Bill', options: due.value, required: true }] : []),
  { key: 'reason', label: kind.value === 'RECEIPT' ? 'What the client money is for' : 'Reason', type: 'area', required: true },
])
async function action(endpoint: string, body?: unknown) { if (await form.submit(() => post(props.path + endpoint, body))) await props.refresh() }
</script>

<template>
  <div class="space-y-4">
    <template v-if="trust">
      <div class="flex flex-wrap items-baseline justify-between gap-2"><h2 class="font-semibold">Client money held</h2><b class="text-lg tabular-nums">{{ formatMoney(data.trustBalance, data.currency) }}</b></div>
      <details v-if="can('law.trust.move') && !['ASKED', 'DECLINED'].includes(String(record.values.state))" class="rounded-md border border-line p-3">
        <summary class="cursor-pointer font-medium">Record client money</summary>
        <label class="mt-3 block">Movement<select v-model="kind" class="input mt-1 w-full"><option v-for="o in options(MOVES)" :key="o.id" :value="o.id">{{ o.name }}</option></select></label>
        <p v-if="kind === 'RECEIPT'" class="mt-2 text-quiet">Use this for a retainer held in the client money bank account.</p>
        <LawForm :key="kind" class="mt-3" label="Save movement" :fields="moveFields" :save="async (v) => { await post(path + '/trust', { key: trustKey, kind, amount: words(v.amount), reason: words(v.reason), billId: words(v.billId), reversesId: words(v.reversesId) }); trustKey = newKey(); await refresh() }" />
      </details>
      <p v-if="!data.trust.length" class="text-quiet">No movements yet.</p>
      <ul v-else class="divide-y divide-line">
        <li v-for="t in data.trust" :key="t.id" class="space-y-2 py-3">
          <div class="flex flex-wrap justify-between gap-x-3"><b>{{ t.number }} · {{ MOVES[t.kind] }}</b><span class="tabular-nums">{{ formatMoney(t.amount, data.currency) }}</span></div>
          <p class="wrap-anywhere">{{ t.reason }}</p>
          <p :class="t.postedOn ? 'text-success' : t.rejectedAt ? 'text-quiet' : 'text-warning'">{{ t.postedOn ? 'Posted ' + formatDate(t.postedOn) : t.rejectedAt ? 'Refused' : 'Waiting for approval' }}</p>
          <div v-if="!t.postedOn && !t.rejectedAt && t.askedBy !== data.personId && can('law.trust.approve')" class="flex flex-wrap gap-2"><UButton size="sm" :loading="form.busy.value" @click="action('/trust/' + t.id, { approve: true })">Approve movement</UButton><UButton size="sm" color="neutral" variant="outline" :disabled="form.busy.value" @click="action('/trust/' + t.id, { approve: false })">Refuse</UButton></div>
        </li>
      </ul>
    </template>
    <template v-else>
      <h2 class="font-semibold">Bills</h2>
      <details v-if="!data.bills.some((b) => b.state === 'DRAFT') && !['ASKED', 'DECLINED'].includes(String(record.values.state))" class="rounded-md border border-line p-3">
        <summary class="cursor-pointer font-medium">Draft a bill</summary>
        <LawForm class="mt-3" label="Make draft" :fields="[...(record.values.arrangement === 'TEXT' ? [{ key: 'fee', label: 'Agreed fee', type: 'money', required: true }] : []), { key: 'adjustment', label: 'Fee adjustment', type: 'money', help: 'Enter a minus amount to reduce fees.' }, { key: 'reason', label: 'Reason for changing fees', type: 'area' }]" :save="async (v) => { await post(path + '/bills', { key: billKey, fee: words(v.fee), adjustment: words(v.adjustment), reason: words(v.reason) }); billKey = newKey(); await refresh() }" />
      </details>
      <p v-if="!data.bills.length" class="text-quiet">No bills yet.</p>
      <ul v-else class="divide-y divide-line">
        <li v-for="b in data.bills" :key="b.id" class="space-y-2 py-3">
          <div class="flex flex-wrap justify-between gap-x-3"><b>{{ b.number || STATES[b.state] }} · {{ formatDate(b.date) }}</b><span class="tabular-nums">{{ formatMoney(b.total, data.currency) }}</span></div>
          <p class="text-quiet">Fees {{ formatMoney(b.fees, data.currency) }} · Expenses {{ formatMoney(b.expenses, data.currency) }}<template v-if="Number(b.adjustment)"> · Adjustment {{ formatMoney(b.adjustment, data.currency) }}</template></p>
          <p v-if="b.reason" class="text-quiet wrap-anywhere">{{ b.reason }}</p>
          <p v-if="b.state === 'ISSUED' && b.balance !== null">Unpaid {{ formatMoney(b.balance, data.currency) }}</p>
          <RouterLink v-if="b.invoiceId && can('accounting.invoice.view')" :to="`/r/accounting.invoice/${b.invoiceId}`" class="link">Open invoice</RouterLink>
          <div v-if="b.state === 'DRAFT'" class="flex flex-wrap gap-2"><UButton size="sm" :loading="form.busy.value" @click="action('/bills/' + b.id + '/issue')">Issue invoice</UButton><UButton color="neutral" size="sm" variant="outline" :disabled="form.busy.value" @click="action('/bills/' + b.id + '/cancel')">Cancel draft</UButton></div>
        </li>
      </ul>
    </template>
    <p v-if="form.problem.value" class="text-bad" role="alert">{{ Object.values(form.fields.value)[0] || form.problem.value }}</p>
  </div>
</template>

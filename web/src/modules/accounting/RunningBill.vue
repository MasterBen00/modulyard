<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatMoment, formatMoney, today } from '../../core/format'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** The bill of something that goes on for a while: charges as they happen, payments at any time, and an invoice when it is wanted. */
const props = defineProps<{ type: string; id: string; title?: string; empty?: string }>()
interface Line { id: string; text: string; on: string; quantity: string; price: string; amount: string; reason: string | null; undone: boolean; undoes: boolean; invoice: string | null; person: string | null; at: string }
interface Bill {
  charges: Line[]; charged: string; worth: string; paid: string; left: string; open: string
  payments: { id: string; number: string; date: string; refund: boolean; amount: string; state: string; account: string }[]
  invoices: { id: string; number: string | null; kind: string; state: string; total: string; balance: string }[]
  accounts: { id: string; name: string }[]; canPay: boolean; canCharge: boolean; canBill: boolean; online: boolean
}
const client = useQueryClient()
const router = useRouter()
const path = computed(() => `/api/accounting/running/${props.type}/${props.id}`)
const { data: bill, error } = useQuery({ queryKey: computed(() => ['side', 'running', props.type, props.id]), queryFn: () => get<Bill>(path.value) })
const refresh = () => Promise.all([['record'], ['list'], ['side']].map((queryKey) => client.invalidateQueries({ queryKey })))

const all = ref(false)
const lines = computed(() => bill.value?.charges.filter((c) => all.value || !(c.undone || c.undoes)) ?? [])
const hidden = computed(() => (bill.value?.charges.length ?? 0) - lines.value.length)
const left = computed(() => Number(bill.value?.left ?? 0))

type Doing = 'pay' | 'refund' | 'charge' | 'undo'
const doing = ref<Doing | null>(null)
const undoing = ref<Line | null>(null)
const titles: Record<Doing, string> = { pay: 'Record a payment', refund: 'Give money back', charge: 'Add a charge', undo: 'Take back a charge' }
const form = useForm()
const v = ref({ amount: '', account: '', method: 'CASH', reference: '', date: '', text: '', quantity: '1', reason: '', requestId: '' })
const methods = { CASH: 'Cash', BANK: 'Bank transfer', CHEQUE: 'Cheque', CARD: 'Card', WALLET: 'Mobile wallet', OTHER: 'Other' }
function start(kind: Doing, line: Line | null = null) {
  const amount = kind === 'pay' ? Math.max(left.value, 0) : kind === 'refund' ? Math.max(-left.value, 0) : 0
  v.value = { amount: amount ? String(Number(amount.toFixed(3))) : '', account: bill.value?.accounts[0]?.id ?? '', method: 'CASH', reference: '', date: today(), text: '', quantity: '1', reason: '', requestId: crypto.randomUUID() }
  undoing.value = line
  form.problem.value = ''
  form.fields.value = {}
  doing.value = kind
}
const text = (s: string) => s.trim() || null
async function save() {
  const x = v.value
  const kind = doing.value!
  const ok = await form.submit(() => kind === 'undo' ? post(`${path.value}/charges/${undoing.value!.id}/undo`, { reason: x.reason })
    : kind === 'charge' ? post(`${path.value}/charges`, { text: x.text, quantity: text(x.quantity), price: text(x.amount), reason: text(x.reason), date: text(x.date), requestId: x.requestId })
      : post(`${path.value}/${kind === 'pay' ? 'payments' : 'refunds'}`, { amount: text(x.amount), accountId: x.account || null, method: x.method, reference: text(x.reference), date: text(x.date), requestId: x.requestId }))
  if (!ok) return
  doing.value = null
  toast('Saved')
  await refresh()
}
const billing = ref(false)
async function invoice() {
  billing.value = true
  try {
    const made = await post<{ id: string }>(`${path.value}/invoice`)
    await refresh()
    if (can('accounting.invoice.view')) await router.push(`/r/accounting.invoice/${made.id}`)
    else toast('The invoice is ready as a draft')
  } catch (e) { toast(e instanceof Error ? e.message : 'Something went wrong.', true) } finally { billing.value = false }
}
</script>

<template>
  <section v-if="bill" class="panel p-4 text-sm" :aria-label="title ?? 'Bill'">
    <h2 class="font-semibold">{{ title ?? 'Bill' }}</h2>
    <p v-if="!bill.charges.length" class="mt-2 text-quiet">{{ empty ?? 'Nothing is charged yet.' }}</p>
    <ul v-else class="mt-3 divide-y divide-line border-y border-line">
      <li v-for="c in lines" :key="c.id" class="flex justify-between gap-3 py-2" :class="(c.undone || c.undoes) && 'text-quiet'">
        <span class="min-w-0"><span class="break-words" :class="c.undone && 'line-through'">{{ c.text }}</span><template v-if="Number(c.quantity) !== 1 && !c.undoes"> x {{ Number(c.quantity) }}</template>
          <span class="block text-xs text-quiet">{{ formatDate(c.on) }}{{ c.person ? `, ${c.person}` : '' }}{{ c.reason ? `. ${c.reason}` : '' }}</span>
          <button v-if="bill.canCharge && !c.undone && !c.undoes" type="button" class="link text-xs" :title="formatMoment(c.at)" :aria-label="`Take back ${c.text}`" @click="start('undo', c)">Take back</button></span>
        <span class="shrink-0 tabular-nums">{{ formatMoney(c.amount) }}</span>
      </li>
    </ul>
    <button v-if="hidden || all" type="button" class="link mt-2 text-xs" @click="all = !all">{{ all ? 'Hide what was taken back' : 'Show what was taken back' }}</button>
    <dl class="mt-3 space-y-1.5 tabular-nums">
      <div class="flex justify-between gap-3"><dt class="text-quiet">Charged, with tax</dt><dd>{{ formatMoney(bill.charged) }}</dd></div>
      <div v-if="Number(bill.worth) !== Number(bill.charged)" class="flex justify-between gap-3"><dt class="text-quiet">Whole price</dt><dd>{{ formatMoney(bill.worth) }}</dd></div>
      <div class="flex justify-between gap-3"><dt class="text-quiet">Paid</dt><dd>{{ formatMoney(bill.paid) }}</dd></div>
      <div v-if="left" class="flex justify-between gap-3 font-medium"><dt>{{ left > 0 ? 'Left to pay' : 'To give back' }}</dt><dd>{{ formatMoney(Math.abs(left)) }}</dd></div>
    </dl>
    <ul v-if="bill.payments.length || bill.invoices.length" class="mt-3 divide-y divide-line border-t border-line">
      <li v-for="p in bill.payments" :key="p.id" class="flex justify-between gap-3 py-2"><span><component :is="can('accounting.receipt.view') ? 'RouterLink' : 'span'" :to="`/r/accounting.receipt/${p.id}`" :class="can('accounting.receipt.view') && 'link'">{{ p.refund ? 'Given back' : 'Paid' }}</component> <span class="text-quiet">{{ formatDate(p.date) }}, {{ p.account }}{{ p.state === 'POSTED' ? '' : ', reversed' }}</span></span><span class="shrink-0 tabular-nums">{{ formatMoney(p.amount) }}</span></li>
      <li v-for="i in bill.invoices" :key="i.id" class="flex justify-between gap-3 py-2"><span><component :is="can('accounting.invoice.view') ? 'RouterLink' : 'span'" :to="`/r/accounting.invoice/${i.id}`" :class="can('accounting.invoice.view') && 'link'">{{ i.kind === 'CREDIT' ? 'Credit note' : 'Invoice' }} {{ i.state === 'DRAFT' ? '' : i.number }}</component> <span class="text-quiet">{{ i.state === 'DRAFT' ? 'draft' : i.state === 'PAID' ? 'settled' : `${formatMoney(i.balance)} open` }}</span></span><span class="shrink-0 tabular-nums">{{ formatMoney(i.total) }}</span></li>
    </ul>
    <div class="mt-3 flex flex-wrap gap-2">
      <UButton v-if="bill.canPay && left > 0" color="neutral" variant="outline" icon="i-lucide-banknote" @click="start('pay')">Record payment</UButton>
      <UButton v-if="bill.canPay && Number(bill.paid) > 0" color="neutral" variant="outline" icon="i-lucide-undo-2" @click="start('refund')">Give back</UButton>
      <UButton v-if="bill.canCharge" color="neutral" variant="outline" icon="i-lucide-plus" @click="start('charge')">Add charge</UButton>
      <UButton v-if="bill.canBill && Number(bill.open)" color="neutral" variant="outline" icon="i-lucide-receipt-text" :loading="billing" @click="invoice">{{ Number(bill.open) < 0 ? 'Make credit note' : 'Make invoice' }}</UButton>
    </div>
    <ModalDialog v-if="doing" :title="titles[doing]" @close="doing = null">
      <form class="space-y-4" novalidate @submit.prevent="save">
        <p v-if="undoing" class="text-sm">{{ undoing.text }}, {{ formatMoney(undoing.amount) }}</p>
        <TextField v-if="doing === 'charge'" v-model="v.text" label="What for" required maxlength="200" :error="form.fields.value.text" />
        <div v-if="doing !== 'undo'" class="grid grid-cols-2 gap-4">
          <TextField v-if="doing === 'charge'" v-model="v.quantity" label="How many" inputmode="decimal" :error="form.fields.value.quantity" />
          <TextField v-model="v.amount" :label="doing === 'charge' ? 'Price for one, with tax' : 'Amount'" inputmode="decimal" required :error="form.fields.value.amount || form.fields.value.price" />
          <TextField v-model="v.date" label="Date" type="date" :error="form.fields.value.date" />
        </div>
        <template v-if="doing === 'pay' || doing === 'refund'">
          <FormField v-slot="x" :label="doing === 'pay' ? 'Received in' : 'Paid from'" required :error="form.fields.value.accountId"><select :id="x.id" v-model="v.account" class="input"><option v-for="a in bill.accounts" :key="a.id" :value="a.id">{{ a.name }}</option></select></FormField>
          <div class="grid grid-cols-2 gap-4"><FormField v-slot="x" label="Method"><select :id="x.id" v-model="v.method" class="input"><option v-for="(name, key) in methods" :key="key" :value="key">{{ name }}</option></select></FormField><TextField v-model="v.reference" label="Reference" maxlength="200" /></div>
        </template>
        <FormField v-if="doing === 'undo' || doing === 'charge'" v-slot="x" :label="doing === 'undo' ? 'Why' : 'Why, needed for a discount'" :required="doing === 'undo'" :error="form.fields.value.reason"><textarea :id="x.id" v-model="v.reason" class="input min-h-20" maxlength="1000" /></FormField>
        <p v-if="doing === 'charge'" class="text-sm text-quiet">A minus sign in the price makes it a discount.</p>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">{{ doing === 'undo' ? 'Take back' : 'Save' }}</UButton>
      </form>
    </ModalDialog>
  </section>
  <p v-else-if="error" role="alert" class="panel p-4 text-sm text-bad">{{ error.message }}</p>
</template>

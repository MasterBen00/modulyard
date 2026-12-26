<script lang="ts">
export type Kind = 'pay' | 'refund' | 'charge' | 'receive' | 'return' | 'keep' | 'undo'
</script>

<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import { today } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { orNull, useRefresh, type Charge, type Money } from './kit'

/** Everything about money that is written down by hand. Payments and deposits go into the books at once. */
const props = defineProps<{ id: string; money: Money; kind: Kind; charge?: Charge | null }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const kinds: Record<Kind, { title: string; path: string; cash?: string; reason?: boolean; done: string }> = {
  pay: { title: 'Record a payment', path: 'payments', cash: 'Received in', done: 'Payment recorded' }, refund: { title: 'Record a refund', path: 'refunds', cash: 'Paid from', done: 'Refund recorded' },
  charge: { title: 'Add a charge', path: 'charges', reason: true, done: 'Charge added' }, undo: { title: 'Take back a charge', path: '', reason: true, done: 'Charge taken back' },
  receive: { title: 'Receive the deposit', path: 'deposit/receive', cash: 'Received in', done: 'Deposit recorded' }, return: { title: 'Give back the deposit', path: 'deposit/return', cash: 'Paid from', done: 'Deposit given back' },
  keep: { title: 'Keep part of the deposit', path: 'deposit/keep', reason: true, done: 'Deposit kept' },
}
const kind = kinds[props.kind]
const plain = (n: number) => (n > 0 ? String(Number(n.toFixed(3))) : '')
const left = Number(props.money.owed) - Number(props.money.unused)
const held = Number(props.money.held)
const amount = ref(plain({ pay: left > 0 ? left : Number(props.money.waiting) - Number(props.money.unused), refund: -left, charge: 0, undo: 0, receive: Number(props.money.deposit) - held, return: held, keep: Math.min(left, held) }[props.kind]))
const account = ref(props.money.accounts[0]?.id ?? '')
const method = ref('CASH')
const reference = ref('')
const date = ref(today())
const text = ref('')
const reason = ref('')
const methods = { CASH: 'Cash', BANK: 'Bank transfer', CHEQUE: 'Cheque', CARD: 'Card', WALLET: 'Mobile wallet', OTHER: 'Other' }
async function save() {
  const path = props.kind === 'undo' ? `charges/${props.charge!.id}/undo` : kind.path
  if (!(await form.submit(() => post(`/api/property/leases/${props.id}/${path}`, {
    amount: orNull(amount.value), reason: orNull(reason.value), ...(props.kind === 'undo' ? {} : props.kind === 'charge' ? { text: text.value } : { date: orNull(date.value), accountId: account.value || null, method: method.value, reference: orNull(reference.value) }),
  })))) return
  toast(kind.done)
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title="kind.title" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <p v-if="charge" class="text-sm">{{ charge.text }}</p>
      <TextField v-if="props.kind === 'charge'" v-model="text" label="What for" required maxlength="200" :error="form.fields.value.text" />
      <div v-if="props.kind !== 'undo'" class="grid grid-cols-2 gap-4"><TextField v-model="amount" label="Amount" inputmode="decimal" required :error="form.fields.value.amount" /><TextField v-if="props.kind !== 'charge'" v-model="date" label="Date" type="date" :error="form.fields.value.date" /></div>
      <p v-if="props.kind === 'charge'" class="text-sm text-quiet">With tax. A minus sign makes it a discount.</p>
      <template v-if="kind.cash">
        <FormField v-slot="x" :label="kind.cash" required :error="form.fields.value.accountId"><select :id="x.id" v-model="account" class="input"><option v-for="a in money.accounts" :key="a.id" :value="a.id">{{ a.name }}</option></select></FormField>
        <div class="grid grid-cols-2 gap-4"><FormField v-if="props.kind === 'pay' || props.kind === 'refund'" v-slot="x" label="Method"><select :id="x.id" v-model="method" class="input"><option v-for="(title, key) in methods" :key="key" :value="key">{{ title }}</option></select></FormField><TextField v-model="reference" label="Reference" maxlength="100" /></div>
      </template>
      <FormField v-if="kind.reason" v-slot="x" label="Why" required :error="form.fields.value.reason"><textarea :id="x.id" v-model="reason" class="input min-h-20" maxlength="2000" /></FormField>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">{{ props.kind === 'undo' ? 'Take back' : 'Record' }}</UButton>
    </form>
  </ModalDialog>
</template>

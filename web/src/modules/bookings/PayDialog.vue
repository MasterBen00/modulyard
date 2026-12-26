<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import { today } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { useRefresh, type Money } from './times'

/** Money that came in or went back, written down by hand. It goes into the books at once. */
const props = defineProps<{ id: string; money: Money; back?: boolean }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const toPay = Math.max(Number(props.money.deposit) - Number(props.money.paid), 0)
const amount = ref(props.back ? (Number(props.money.giveBack) ? props.money.giveBack : props.money.paid) : toPay ? (Number(props.money.paid) ? String(toPay) : props.money.deposit) : props.money.left)
const account = ref(props.money.accounts[0]?.id ?? '')
const method = ref('CASH')
const reference = ref('')
const date = ref(today())
const methods = { CASH: 'Cash', BANK: 'Bank transfer', CHEQUE: 'Cheque', CARD: 'Card', WALLET: 'Mobile wallet', OTHER: 'Other' }
async function save() {
  if (!(await form.submit(() => post(`/api/bookings/${props.id}/${props.back ? 'refunds' : 'payments'}`, { amount: amount.value, accountId: account.value || null, method: method.value, reference: reference.value, date: date.value || null })))) return
  toast(props.back ? 'Refund recorded' : 'Payment recorded')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title="back ? 'Record a refund' : 'Record a payment'" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <div class="grid grid-cols-2 gap-4"><TextField v-model="amount" label="Amount" inputmode="decimal" required :error="form.fields.value.amount" /><TextField v-model="date" label="Date" type="date" :error="form.fields.value.date" /></div>
      <FormField v-slot="x" :label="back ? 'Paid from' : 'Received in'" required :error="form.fields.value.accountId"><select :id="x.id" v-model="account" class="input"><option v-for="a in money.accounts" :key="a.id" :value="a.id">{{ a.name }}</option></select></FormField>
      <div class="grid grid-cols-2 gap-4"><FormField v-slot="x" label="Method"><select :id="x.id" v-model="method" class="input"><option v-for="(title, key) in methods" :key="key" :value="key">{{ title }}</option></select></FormField><TextField v-model="reference" label="Reference" maxlength="100" /></div>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Record</UButton>
    </form>
  </ModalDialog>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import { today } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { orNull, useRefresh, type Account, type Late } from './kit'

const props = defineProps<{ late: Late; accounts: Account[] }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const amount = ref(String(Number(props.late.balance)))
const date = ref(today())
const account = ref(props.accounts[0]?.id ?? '')
const reference = ref('')
async function save() {
  if (!(await form.submit(() => post('/api/property/payments', { contactId: props.late.contact, leaseId: props.late.lease, amount: orNull(amount.value), date: orNull(date.value), accountId: account.value || null, reference: orNull(reference.value) })))) return
  toast('Payment recorded')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title="`Payment of ${late.name}`" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <p class="text-sm text-quiet">It pays the oldest invoices first.</p>
      <div class="grid grid-cols-2 gap-4"><TextField v-model="amount" label="Amount" inputmode="decimal" required :error="form.fields.value.amount" /><TextField v-model="date" label="Date" type="date" :error="form.fields.value.date" /></div>
      <FormField v-slot="x" label="Received in" required :error="form.fields.value.accountId"><select :id="x.id" v-model="account" class="input"><option v-for="a in accounts" :key="a.id" :value="a.id">{{ a.name }}</option></select></FormField>
      <TextField v-model="reference" label="Reference" maxlength="100" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Record</UButton>
    </form>
  </ModalDialog>
</template>

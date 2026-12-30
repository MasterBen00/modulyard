<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import SelectField from './SelectField.vue'
import { API, decimal, type Named } from './kit'

const props = defineProps<{ record: Rec; type: RecordType }>()
const client = useQueryClient()
const mayDecide = computed(() => props.record.values.decision === 'OPEN' && can('laundry.money.record') && can('laundry.claim.decide'))
const { data: cash, error } = useQuery({ queryKey: ['laundry', 'cash'], queryFn: () => get<Named[]>(API + '/cash'), enabled: mayDecide })
const decision = ref('')
const reason = ref('')
const amount = ref('')
const accountId = ref('')
const form = useForm()
const fields = computed(() => form.fields.value)
async function decide() {
  if (!(await form.submit(() => post(API + `/claims/${props.record.id}/decide`, { decision: decision.value, reason: reason.value, amount: decimal(amount.value), accountId: accountId.value || null })))) return
  await Promise.all(['record', 'side', 'list'].map((key) => client.invalidateQueries({ queryKey: [key] })))
  toast('Claim decided')
}
</script>

<template>
  <section v-if="mayDecide" class="panel space-y-3 p-4" aria-label="Claim decision">
    <h2 class="font-semibold">Decide claim</h2>
    <form class="space-y-3" novalidate @submit.prevent="decide">
      <SelectField v-model="decision" label="Decision" placeholder="Choose a decision" :error="fields.decision" :options="[{ value: 'DECLINED', label: 'Decline' }, { value: 'CREDIT', label: 'Post a credit note' }, { value: 'PAID', label: 'Record a payout' }]" />
      <TextField v-model="reason" label="Reason for the decision" :error="fields.reason" />
      <TextField v-if="decision === 'CREDIT' || decision === 'PAID'" v-model="amount" label="Award amount" inputmode="decimal" :error="fields.amount" />
      <SelectField v-if="decision === 'PAID'" v-model="accountId" label="Paid from" placeholder="Choose an account" :error="fields.accountId" :options="(cash || []).map(a => ({ value: a.id, label: a.name }))" />
      <p v-if="error || (form.problem.value && !Object.keys(fields).length)" class="text-bad" role="alert">{{ error?.message || form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Save decision</UButton>
    </form>
  </section>
</template>

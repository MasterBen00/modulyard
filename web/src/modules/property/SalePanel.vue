<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** What the buyer of a unit paid, and passing the sale on to somebody else. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Part { id: string; text: string; dueOn: string; amount: string; invoiceId: string | null; number: string | null; balance: string | null }
const client = useQueryClient()
const { data } = useQuery({ queryKey: computed(() => ['property', 'sale', props.record.id, props.record.version]), queryFn: () => get<{ parts: Part[]; billed: string; paid: string; late: string }>(`/api/m/property/sales/${props.record.id}`) })
const state = (p: Part) => (!p.invoiceId ? 'Not billed yet' : Number(p.balance) === 0 ? 'Paid' : p.dueOn < today() ? 'Late' : 'Billed')
const booked = computed(() => props.record.values.state === 'BOOKED')
const asking = ref(false)
const buyer = ref<string | null>(null)
const reason = ref('')
const form = useForm()
async function send() {
  if (!(await form.submit(() => post(`/api/m/property/sales/${props.record.id}/transfer`, { contactId: buyer.value, reason: reason.value || null })))) return
  toast('The sale has a new buyer')
  asking.value = false
  await Promise.all(['record', 'list', 'side', 'property'].map((key) => client.invalidateQueries({ queryKey: [key] })))
}
</script>

<template>
  <section v-if="data && record.values.state !== 'DRAFT'" class="panel p-4 text-sm" aria-label="Payments">
    <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Payments</h2><UButton v-if="booked && can('property.invoices.create')" size="sm" color="neutral" variant="outline" @click="asking = true">Change buyer</UButton></div>
    <dl class="mt-3 space-y-1.5">
      <div class="flex justify-between gap-3"><dt class="text-quiet">Billed, with tax</dt><dd class="tabular-nums">{{ formatMoney(data.billed) }}</dd></div>
      <div class="flex justify-between gap-3"><dt class="text-quiet">Paid</dt><dd class="tabular-nums">{{ formatMoney(data.paid) }}</dd></div>
      <div v-if="Number(data.late)" class="flex justify-between gap-3 text-bad"><dt>Late</dt><dd class="tabular-nums">{{ formatMoney(data.late) }}</dd></div>
    </dl>
    <ul class="mt-3 divide-y divide-line border-t border-line">
      <li v-for="p in data.parts" :key="p.id" class="flex justify-between gap-3 py-2 last:pb-0">
        <span class="min-w-0"><span class="block break-words">{{ p.text }}</span><span class="text-quiet">{{ formatDate(p.dueOn) }}<template v-if="p.invoiceId">, <RouterLink :to="`/r/accounting.invoice/${p.invoiceId}`" class="link">{{ p.number }}</RouterLink></template></span></span>
        <span class="shrink-0 text-right"><span class="block tabular-nums">{{ formatMoney(p.amount) }}</span><span :class="state(p) === 'Late' ? 'text-bad' : 'text-quiet'">{{ state(p) }}</span></span>
      </li>
    </ul>
    <ModalDialog v-if="asking" title="Change the buyer" @close="asking = false">
      <form class="space-y-4" novalidate @submit.prevent="send">
        <p class="text-sm text-quiet">The next invoices go to the new buyer. Earlier ones stay as they are. The two people settle between themselves what was paid already.</p>
        <FormField v-slot="x" label="New buyer" required :error="form.fields.value.contactId"><LinkInput :id="x.id" v-model="buyer" link-to="contacts.contact" /></FormField>
        <TextField v-model="reason" label="Why" maxlength="500" :error="form.fields.value.reason" />
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Change buyer</UButton>
      </form>
    </ModalDialog>
  </section>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { formatDate } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { takeBack } from './bill'
import * as money from './money'
import { amount, ask, bill, findReceipt, saveBill, setCustomer, till } from './till'
import type { Customer, SavedReceipt } from './types'

const emit = defineEmits<{ close: [] }>()
const number = ref('')
const receipt = ref<SavedReceipt | null>(null)
const chosen = reactive<Record<string, { quantity: string; damaged: boolean }>>({})
const problem = ref('')
const form = useForm()
const look = () => form.submit(async () => {
  receipt.value = await findReceipt(number.value.trim())
  for (const l of receipt.value.lines) chosen[l.id] = { quantity: '', damaged: false }
})
async function add() {
  const r = receipt.value!
  const lines = r.lines.filter((l) => chosen[l.id]!.quantity.trim()).map((l) => ({ id: l.id, left: l.left, name: l.description, quantity: money.typed(chosen[l.id]!.quantity), damaged: chosen[l.id]!.damaged }))
  if (!lines.length) return (problem.value = 'Enter how much comes back.')
  const wrong = lines.find((l) => l.quantity === null || money.compare(l.quantity, 0) <= 0 || money.compare(l.quantity, l.left) > 0)
  if (wrong) return (problem.value = `Of ${wrong.name}, up to ${money.short(wrong.left)} can come back.`)
  if (bill.value.lines.some((l) => l.returnsLine)) return (problem.value = 'Finish the return that is on the bill first. One receipt at a time.')
  if (bill.value.lines.length && r.taxIncluded !== bill.value.included) return (problem.value = 'This receipt was made with other tax settings. Finish the bill first, then make the return.')
  takeBack(bill.value, r, lines.map((l) => ({ ...l, quantity: l.quantity! })))
  await saveBill()
  if (r.contactId && !bill.value.customer) await ask<Customer>('GET', `/api/pos/customers/${r.contactId}`).then(setCustomer, () => {})
  emit('close')
}
</script>

<template>
  <ModalDialog title="Return or exchange" wide @close="emit('close')">
    <form class="flex items-end gap-2" novalidate @submit.prevent="look">
      <TextField v-model="number" class="flex-1" label="Number on the receipt" autofocus autocomplete="off" autocapitalize="characters" placeholder="T1-12-0034" :error="form.problem.value ? (form.fields.value.number ?? form.problem.value) : undefined" />
      <UButton type="submit" size="lg" :loading="form.busy.value" :disabled="!number.trim()">Find</UButton>
    </form>
    <form v-if="receipt" class="mt-5 space-y-4" novalidate @submit.prevent="add">
      <p class="text-sm text-quiet">{{ receipt.number }}, {{ formatDate(receipt.soldAt) }}, {{ amount(receipt.total) }}{{ receipt.contact ? `, ${receipt.contact}` : '' }}</p>
      <p class="text-sm"><strong>Sold at</strong> {{ receipt.sourceBranch ?? receipt.sourceTill }} · <strong>Returning to</strong> {{ till?.branch ?? till?.name }}</p>
      <p v-if="receipt.crossStore" class="text-sm text-quiet">A manager must approve this return from another store.</p>
      <ul class="divide-y divide-line rounded-lg border border-line">
        <li v-for="l in receipt.lines" :key="l.id" class="flex flex-wrap items-center gap-3 p-3 text-sm">
          <div class="min-w-40 flex-1"><p class="font-medium">{{ l.description }}</p><p class="text-quiet tabular-nums">{{ money.short(l.quantity) }} for {{ amount(l.amount) }}{{ money.compare(l.left, l.quantity) ? `, ${money.short(l.left)} can still come back` : '' }}</p></div>
          <template v-if="money.compare(l.left, 0) > 0">
            <label class="flex cursor-pointer items-center gap-2"><input v-model="chosen[l.id]!.damaged" type="checkbox" />Damaged</label>
            <input v-model="chosen[l.id]!.quantity" class="input min-h-11 w-20 text-right tabular-nums" inputmode="decimal" autocomplete="off" placeholder="0" :aria-label="`Comes back: ${l.description}`" />
          </template>
        </li>
      </ul>
      <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
      <UButton type="submit" size="lg">Put on the bill</UButton>
      <p class="text-sm text-quiet">For an exchange, add the new items to the same bill afterwards.</p>
    </form>
  </ModalDialog>
</template>

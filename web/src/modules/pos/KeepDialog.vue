<script setup lang="ts">
import { computed, ref } from 'vue'
import { formatDate } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import * as money from './money'
import { newKey } from './store'
import { amount, bill, putAside, start, sums } from './till'
import type { Layaway } from './types'

const emit = defineEmits<{ close: []; customer: [] }>()
const day = (ahead: number) => new Intl.DateTimeFormat('en-CA').format(Date.now() + ahead * 86_400_000)
const until = ref(day(30))
const methods = start.value!.methods.filter((m) => ['CASH', 'CARD', 'WALLET'].includes(m.kind))
const method = ref(methods[0]?.id ?? '')
const deposit = ref('')
const reference = ref('')
const done = ref<Layaway>()
const { busy, problem, fields, submit } = useForm()
const stop = computed(() => {
  if (bill.value.lines.some((l) => l.returnsLine || l.card)) return 'Returns and gift cards cannot be put aside.'
  if (bill.value.coupon) return 'Take the discount code off first.'
  return ''
})
const given = computed(() => (deposit.value.trim() ? money.typed(deposit.value) : '0'))
const bad = computed(() => (given.value === null || money.compare(given.value, 0) < 0 ? 'Enter an amount.' : money.compare(given.value, sums.value.total) > 0 ? `The goods cost ${amount(sums.value.total)}.` : ''))
const key = newKey()
const save = () => { if (!bad.value) return submit(async () => { done.value = await putAside(until.value, method.value, given.value!, reference.value.trim(), key) }) }
</script>

<template>
  <ModalDialog :title="done ? `Kept as ${done.number}` : 'Keep for a customer'" @close="emit('close')">
    <div v-if="done" class="space-y-4 text-sm">
      <p>Put the goods aside for <b>{{ done.contact }}</b> until {{ formatDate(done.keepUntil) }}. Write <b>{{ done.number }}</b> on them.</p>
      <p v-if="done.missing.length" class="rounded-xl bg-warning/15 px-4 py-3">Not all in stock yet: {{ done.missing.join(', ') }}</p>
      <dl class="grid grid-cols-[1fr_auto] gap-y-1.5 tabular-nums"><dt>Total</dt><dd class="text-right">{{ amount(done.total) }}</dd><dt>Paid now</dt><dd class="text-right">{{ amount(done.paid) }}</dd><dt class="font-medium">Left to pay</dt><dd class="text-right font-medium">{{ amount(money.subtract(done.total, done.paid)) }}</dd></dl>
      <UButton size="lg" @click="emit('close')">Next customer</UButton>
    </div>
    <p v-else-if="stop" class="text-sm">{{ stop }}</p>
    <div v-else-if="!bill.customer" class="space-y-4 text-sm"><p>Choose the customer first, so that you know whose goods these are.</p><UButton @click="emit('customer')">Choose the customer</UButton></div>
    <form v-else class="space-y-4" novalidate @submit.prevent="save">
      <p class="text-sm text-quiet">{{ bill.customer.name }} pays a part now and the rest when they collect. The total is {{ amount(sums.total) }}, and this price stays.</p>
      <FormField v-slot="f" label="Keep until" :error="fields.keepUntil"><input :id="f.id" v-model="until" type="date" class="input min-h-11" :min="day(0)" :aria-invalid="f.invalid" :aria-describedby="f.describedby" /></FormField>
      <div class="grid grid-cols-2 gap-3">
        <TextField v-model="deposit" label="Paid now" inputmode="decimal" autocomplete="off" placeholder="0" :error="deposit.trim() && bad ? bad : fields.amount" />
        <FormField v-slot="f" label="How" :error="fields.methodId"><select :id="f.id" v-model="method" class="input min-h-11"><option v-for="m in methods" :key="m.id" :value="m.id">{{ m.name }}</option></select></FormField>
      </div>
      <TextField v-if="methods.find((m) => m.id === method)?.askReference" v-model="reference" label="Number on the slip" autocomplete="off" maxlength="100" />
      <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
      <UButton type="submit" size="lg" :loading="busy">Keep the goods</UButton>
    </form>
  </ModalDialog>
</template>

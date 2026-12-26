<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { subtract } from './money'
import { connected, openDrawer, printDirect } from './printer'
import ReceiptPaper from './ReceiptPaper.vue'
import { amount, emailReceipt, start } from './till'
import type { Receipt } from './types'

const props = defineProps<{ receipt: Receipt; fresh: boolean }>()
const emit = defineEmits<{ close: [] }>()
const change = computed(() => props.receipt.payments.filter((p) => p.received && Number(p.received) > Number(p.amount)).map((p) => subtract(p.received!, p.amount))[0])
const email = ref(props.receipt.email ?? '')
const form = useForm()
const always = ref(localStorage.getItem('till-print') === 'yes')
const remember = () => localStorage.setItem('till-print', always.value ? 'yes' : 'no')
async function print() {
  if (!connected()) return window.print()
  try { await printDirect(props.receipt, start.value!) } catch (error) { toast((error as Error).message, true) }
}
async function send() {
  if (await form.submit(() => emailReceipt(props.receipt.id!, email.value.trim()))) toast('The receipt is on its way.')
}
onMounted(() => {
  if (!props.fresh) return
  if (connected() && props.receipt.payments.some((p) => p.received || Number(p.amount) < 0)) openDrawer().catch(() => {})
  if (always.value) void print()
})
</script>

<template>
  <ModalDialog :title="fresh ? 'Done' : receipt.number" wide @close="emit('close')">
    <div class="grid gap-5 sm:grid-cols-[17rem_minmax(0,1fr)]">
      <div class="max-h-96 overflow-y-auto rounded-lg border border-line max-sm:order-2"><ReceiptPaper :receipt :start="start!" /></div>
      <div class="space-y-4">
        <div v-if="fresh" class="rounded-xl bg-success/10 px-4 py-3">
          <template v-if="change"><p class="text-sm">Change</p><p class="text-4xl font-semibold tabular-nums">{{ amount(change) }}</p></template>
          <p v-else class="text-lg font-semibold">{{ Number(receipt.total) < 0 ? `${amount(receipt.total.slice(1))} given back` : `${amount(receipt.total)} paid` }}</p>
        </div>
        <p v-if="!receipt.id" class="text-sm text-quiet">There is no connection. The sale is safe on this device and is sent by itself later.</p>
        <UButton v-if="fresh" size="xl" block autofocus @click="emit('close')">Next sale</UButton>
        <UButton size="lg" block color="neutral" variant="outline" icon="i-lucide-printer" @click="print">Print</UButton>
        <label class="flex cursor-pointer items-center gap-2 text-sm"><input v-model="always" type="checkbox" @change="remember" />Print every receipt by itself</label>
        <form v-if="receipt.id" class="flex items-end gap-2" novalidate @submit.prevent="send">
          <TextField v-model="email" class="flex-1" label="Email the receipt" type="email" autocomplete="off" :error="form.problem.value" />
          <UButton type="submit" color="neutral" variant="outline" :loading="form.busy.value" :disabled="!email.trim()">Send</UButton>
        </form>
      </div>
    </div>
  </ModalDialog>
  <Teleport to="body"><div class="till-print"><ReceiptPaper :receipt :start="start!" /></div></Teleport>
</template>

<style>
.till-print { display: none; }
@media print {
  @page { size: 80mm auto; margin: 0; }
  body:has(.till-print) { background: #fff; }
  body:has(.till-print) > *:not(.till-print) { display: none !important; }
  .till-print { display: block; width: 76mm; }
}
</style>

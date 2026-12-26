<script setup lang="ts">
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { formatDate, formatMoment, formatNumber } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import * as money from './money'
import PinForm from './PinForm.vue'
import { newKey } from './store'
import { amount, ask, bill, cashier, collect, layawayStep, shift, start } from './till'
import type { Layaway } from './types'

const emit = defineEmits<{ close: []; collected: [] }>()
const find = ref('')
const queries = useQueryClient()
const { data, error } = useQuery({ queryKey: computed(() => ['pos', 'kept', find.value.trim()]), queryFn: () => ask<Layaway[]>('GET', `/api/pos/layaways?find=${encodeURIComponent(find.value.trim())}`), staleTime: 0, placeholderData: keepPreviousData })
const one = ref<Layaway | null>(null)
const doing = ref<'' | 'pay' | 'cancel' | 'keep' | 'pin'>('')
const methods = start.value!.methods.filter((m) => ['CASH', 'CARD', 'WALLET'].includes(m.kind))
const method = ref(methods[0]?.id ?? '')
const deposit = ref('')
const until = ref('')
let key = newKey()
let approvalId: string | null = null
const left = (l: Layaway) => money.subtract(l.total, l.paid)
const { busy, problem, fields, submit } = useForm()
function open(l: Layaway | null) { one.value = l; doing.value = '' }
function begin(what: 'pay' | 'cancel' | 'keep') {
  key = newKey()
  approvalId = null
  deposit.value = ''
  until.value = one.value!.keepUntil
  doing.value = what
}
async function done(work: () => Promise<Layaway>, says: string) {
  if (!(await submit(async () => { one.value = await work() }))) return
  doing.value = ''
  if (one.value!.state !== 'OPEN') one.value = null
  toast(says)
  await queries.invalidateQueries({ queryKey: ['pos', 'kept'] })
}
const pay = () => done(() => layawayStep(one.value!.id, 'deposits', { key, deposit: { methodId: method.value, amount: deposit.value.trim() ? (money.typed(deposit.value) ?? deposit.value) : left(one.value!) } }), 'Saved')
const longer = () => done(() => ask<Layaway>('POST', `/api/pos/layaways/${one.value!.id}/keep`, { keepUntil: until.value }), 'Saved')
function cancel() {
  const back = !money.isZero(one.value!.paid) && method.value
  if (back && start.value!.settings.returnsByManagers && !cashier.value?.manager && !approvalId) return void (doing.value = 'pin')
  return done(() => layawayStep(one.value!.id, 'cancel', { key, methodId: back ? method.value : null, approvalId }), 'Cancelled. The goods can be sold again.')
}
async function approved(managerId: string, pin: string) { approvalId = (await ask<{ id: string }>('POST', '/api/pos/approvals', { shiftId: shift.value!.id, managerId, pin })).id }
const take = () => attempt(async () => { await collect(one.value!); emit('collected') })
</script>

<template>
  <ModalDialog :title="one ? `${one.number}, ${one.contact}` : 'Kept for customers'" @close="emit('close')">
    <template v-if="!one">
      <input v-model="find" type="search" class="input min-h-11" aria-label="Name, phone or number" placeholder="Name, phone or number" autofocus />
      <p v-if="error" role="alert" class="mt-3 text-sm text-bad">{{ error.message }}</p>
      <ul v-else class="mt-2 divide-y divide-line">
        <li v-for="l in data" :key="l.id"><button type="button" class="flex min-h-12 w-full items-center justify-between gap-3 rounded-lg px-2 py-2 text-left text-sm hover:bg-raised" @click="open(l)">
          <span class="min-w-0"><span class="block truncate font-medium">{{ l.contact }}</span><span class="block truncate text-quiet">{{ l.number }}, <span :class="l.late && 'font-medium text-bad'">until {{ formatDate(l.keepUntil) }}</span></span></span>
          <span class="shrink-0 text-right tabular-nums">{{ amount(left(l)) }}<span class="block text-quiet">left to pay</span></span>
        </button></li>
        <li v-if="data && !data.length" class="py-6 text-center text-sm text-quiet">Nothing is kept{{ find ? ' under this name' : '' }}.</li>
      </ul>
    </template>
    <PinForm v-else-if="doing === 'pin'" managers button="Approve" :work="approved" @done="doing = 'cancel'; cancel()" />
    <div v-else class="space-y-4 text-sm">
      <ul class="divide-y divide-line border-y border-line"><li v-for="(l, i) in one.lines" :key="i" class="flex justify-between gap-3 py-2"><span class="min-w-0 break-words">{{ formatNumber(money.short(l.quantity)) }} × {{ l.description }}</span><span class="shrink-0 tabular-nums">{{ amount(l.price) }}</span></li></ul>
      <p v-if="one.missing.length" class="rounded-xl bg-warning/15 px-4 py-3">Not all in stock yet: {{ one.missing.join(', ') }}</p>
      <dl class="grid grid-cols-[1fr_auto] gap-y-1.5 tabular-nums">
        <dt>Total</dt><dd class="text-right">{{ amount(one.total) }}</dd>
        <template v-for="(d, i) in one.deposits" :key="i"><dt class="text-quiet">{{ formatMoment(d.at) }}, {{ d.method }}</dt><dd class="text-right text-quiet">{{ amount(d.amount) }}</dd></template>
        <dt class="font-medium">Left to pay</dt><dd class="text-right font-medium">{{ amount(left(one)) }}</dd>
        <dt>Kept until</dt><dd class="text-right" :class="one.late && 'font-medium text-bad'">{{ formatDate(one.keepUntil) }}</dd>
      </dl>
      <p v-if="one.note" class="whitespace-pre-wrap break-words text-quiet">{{ one.note }}</p>
      <div v-if="!doing" class="grid gap-2 sm:grid-cols-2">
        <UButton size="lg" class="justify-center sm:col-span-2" icon="i-lucide-shopping-bag" :disabled="!!bill.order" @click="take">Collect now</UButton>
        <UButton color="neutral" variant="outline" class="justify-center" :disabled="money.isZero(left(one))" @click="begin('pay')">Pay a part</UButton>
        <UButton color="neutral" variant="outline" class="justify-center" @click="begin('keep')">Keep longer</UButton>
        <UButton color="neutral" variant="outline" class="justify-center" @click="begin('cancel')">Cancel it</UButton>
        <UButton color="neutral" variant="ghost" class="justify-center" @click="open(null)">Back to the list</UButton>
      </div>
      <form v-else class="space-y-4 rounded-xl border border-line p-4" novalidate @submit.prevent="doing === 'pay' ? pay() : doing === 'keep' ? longer() : cancel()">
        <FormField v-if="doing === 'keep'" v-slot="f" label="Keep until" :error="fields.keepUntil"><input :id="f.id" v-model="until" type="date" class="input min-h-11" :aria-invalid="f.invalid" :aria-describedby="f.describedby" /></FormField>
        <TextField v-if="doing === 'pay'" v-model="deposit" label="Amount" inputmode="decimal" autocomplete="off" :placeholder="amount(left(one))" :error="fields.amount" />
        <FormField v-if="doing === 'pay' || (doing === 'cancel' && !money.isZero(one.paid))" v-slot="f" :label="doing === 'pay' ? 'How' : `How ${amount(one.paid)} goes back`" :error="fields.methodId">
          <select :id="f.id" v-model="method" class="input min-h-11"><option v-for="m in methods" :key="m.id" :value="m.id">{{ m.name }}</option><option v-if="doing === 'cancel'" value="">Keep it as store credit</option></select>
        </FormField>
        <p v-if="doing === 'cancel'">The goods can be sold to others then.</p>
        <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-bad">{{ problem }}</p>
        <div class="flex gap-2"><UButton type="submit" :loading="busy" :color="doing === 'cancel' ? 'error' : 'primary'">{{ doing === 'cancel' ? 'Cancel it' : 'Save' }}</UButton><UButton color="neutral" variant="outline" @click="doing = ''">Back</UButton></div>
      </form>
    </div>
  </ModalDialog>
</template>

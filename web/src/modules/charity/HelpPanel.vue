<script setup lang="ts">
import { ref, watch } from 'vue'
import { post } from '../../core/api'
import { formatMoney, today } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import ShortList from './ShortList.vue'
import { amountOf, many, type Named, type Short } from './kit'
import { useSide } from './side'

/** Deciding about a request, and writing down what they got. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const path = `/api/charity/help/${props.record.id}`
interface View { given: Short[]; total: string; left: string | null; canDecide: boolean; own: boolean; canPay: boolean; accounts: Named[]; funds: Named[]; before: number }
const { data: h, refresh } = useSide<View>('charity.help', props.record.id, path)
const doing = ref<'yes' | 'no' | 'give' | null>(null)
const v = ref({ amount: '', fund: '', reason: '', tell: true, kind: 'MONEY', what: '', account: '', date: today() })
watch(h, (x) => { if (x && !v.value.account) { v.value.account = x.accounts[0]?.id ?? ''; v.value.fund = String(props.record.values.fundId ?? x.funds[0]?.id ?? '') } }, { immediate: true })
const form = useForm()
let request = crypto.randomUUID()
function start(what: 'yes' | 'no' | 'give') {
  form.problem.value = ''
  form.fields.value = {}
  v.value.amount = what === 'yes' && props.record.values.asked ? String(Number(props.record.values.asked)) : ''
  v.value.reason = ''
  doing.value = what
}
async function go() {
  const x = v.value, what = doing.value
  if (!(await form.submit(() => (what === 'give' ? post(`${path}/give`, { kind: x.kind, what: x.what.trim() || null, amount: amountOf(x.amount), fund: x.fund || null, accountId: x.account || null, date: x.date || null, requestId: request }) : post(`${path}/decide`, { yes: what === 'yes', amount: what === 'yes' ? amountOf(x.amount) : null, fund: what === 'yes' ? x.fund || null : null, reason: x.reason.trim() || null, tell: x.tell && !!props.record.values.email }))))) return
  request = crypto.randomUUID()
  doing.value = null
  v.value.what = ''
  toast('Saved')
  await refresh()
}
</script>

<template>
  <section v-if="h" class="panel space-y-3 p-4 text-sm" aria-label="Help"><h2 class="font-semibold">Help</h2><p v-if="h.before" class="rounded-md bg-warning/10 p-2.5">The same email or phone asked {{ many(h.before, 'time') }} before.</p>
    <template v-if="h.canDecide"><p v-if="h.own">You wrote this down, so somebody else decides.</p><div v-else class="flex flex-wrap gap-2"><UButton size="sm" icon="i-lucide-check" @click="start('yes')">We help</UButton><UButton size="sm" color="neutral" variant="outline" @click="start('no')">Say no</UButton></div></template>
    <template v-if="h.given.length || record.values.state === 'AGREED'"><dl class="space-y-1.5"><div class="flex justify-between gap-3"><dt>Given so far</dt><dd class="tabular-nums">{{ formatMoney(h.total) }}</dd></div><div v-if="h.left !== null" class="flex justify-between gap-3 font-semibold"><dt>Left of what we agreed</dt><dd class="tabular-nums">{{ formatMoney(h.left) }}</dd></div></dl><UButton v-if="h.canPay" size="sm" icon="i-lucide-hand-heart" @click="start('give')">Give something</UButton><ShortList v-if="h.given.length" type="charity.given" usual="GIVEN" :rows="h.given" /></template></section>
  <ModalDialog v-if="doing && h" :title="doing === 'give' ? 'Give something' : doing === 'yes' ? 'We help' : 'Say no'" @close="doing = null"><form class="space-y-4 text-sm" novalidate @submit.prevent="go">
    <template v-if="doing === 'give'"><FormField v-slot="x" label="Kind" :error="form.fields.value.kind"><select :id="x.id" v-model="v.kind" class="input"><option value="MONEY">Money</option><option value="GOODS">Things</option><option value="TIME">Time and advice</option></select></FormField><TextField v-model="v.what" label="What" required maxlength="300" help="The books show only the number of the request, never the name." :error="form.fields.value.what" /></template>
    <TextField v-if="doing !== 'no'" v-model="v.amount" :label="doing === 'yes' ? 'Up to' : v.kind === 'MONEY' ? 'Amount' : 'Worth about'" inputmode="decimal" :error="form.fields.value.amount" :help="doing === 'yes' ? 'Leave it empty when it is not about money.' : undefined" />
    <FormField v-if="doing === 'yes' || (doing === 'give' && v.kind === 'MONEY')" v-slot="x" label="From the fund" :error="form.fields.value.fund ?? form.fields.value.fundId"><select :id="x.id" v-model="v.fund" class="input"><option v-for="f in h.funds" :key="f.id" :value="f.id">{{ f.name }}</option></select></FormField>
    <template v-if="doing === 'give'"><FormField v-if="v.kind === 'MONEY'" v-slot="x" label="Paid from" :error="form.fields.value.accountId"><select :id="x.id" v-model="v.account" class="input"><option v-for="a in h.accounts" :key="a.id" :value="a.id">{{ a.name }}</option></select></FormField><TextField v-model="v.date" type="date" label="Day" :error="form.fields.value.date" /></template>
    <template v-else><FormField v-slot="x" :label="doing === 'no' ? 'Why' : 'A few words'" :required="doing === 'no'" :error="form.fields.value.reason"><textarea :id="x.id" v-model="v.reason" class="input min-h-24" maxlength="2000" /></FormField><label v-if="record.values.email" class="flex items-center gap-2"><input v-model="v.tell" type="checkbox">Send them a mail with this</label></template>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Save</UButton></div></form></ModalDialog>
</template>

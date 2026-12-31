<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import { formatMoney } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { amountOf, type Balance, type Named } from './kit'
import { useSide } from './side'

/** What is left in the fund, from the books, and moving some of it to another one. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface View { balance: Balance; costs: { id: string; name: string; raised: string }[]; canMove: boolean; others: Named[] }
const { data: f, refresh } = useSide<View>('charity.fund', props.record.id, `/api/charity/funds/${props.record.id}`, can('charity.reports.see'))
const moving = ref(false)
const v = ref({ to: '', amount: '', why: '' })
const form = useForm()
async function move() {
  if (!(await form.submit(() => post(`/api/charity/funds/${props.record.id}/move`, { to: v.value.to || null, amount: amountOf(v.value.amount), why: v.value.why.trim() || null })))) return
  moving.value = false
  v.value = { to: '', amount: '', why: '' }
  toast('Moved')
  await refresh()
}
</script>

<template>
  <section v-if="f" class="panel space-y-4 p-4 text-sm" aria-label="Money in this fund"><h2 class="font-semibold">Money in this fund</h2>
    <dl class="space-y-1.5"><div v-if="Number(f.balance.opening)" class="flex justify-between gap-3"><dt>At the start</dt><dd class="tabular-nums">{{ formatMoney(f.balance.opening) }}</dd></div><div class="flex justify-between gap-3"><dt>Came in</dt><dd class="tabular-nums">{{ formatMoney(f.balance.in) }}</dd></div><div class="flex justify-between gap-3"><dt>Went out</dt><dd class="tabular-nums">{{ formatMoney(f.balance.out) }}</dd></div><div class="flex justify-between gap-3 border-t border-line pt-1.5 text-base font-semibold"><dt>Left</dt><dd class="tabular-nums" :class="Number(f.balance.left) < 0 && 'text-bad'">{{ formatMoney(f.balance.left) }}</dd></div></dl>
    <div v-if="f.costs.length"><h3 class="font-medium">Spent on</h3><ul class="mt-1 space-y-1"><li v-for="c in f.costs" :key="c.id" class="flex justify-between gap-3"><span class="min-w-0 break-words">{{ c.name }}</span><span class="tabular-nums">{{ formatMoney(c.raised) }}</span></li></ul></div>
    <p class="text-quiet">Choose the cost centre with this name on a bill or a wage, and it is paid from this fund.</p>
    <UButton v-if="f.canMove && f.others.length" size="sm" color="neutral" variant="outline" icon="i-lucide-arrow-right-left" @click="form.problem.value = ''; moving = true">Move money</UButton></section>
  <ModalDialog v-if="moving && f" title="Move money to another fund" @close="moving = false"><form class="space-y-4 text-sm" novalidate @submit.prevent="move"><p v-if="f.balance.restricted" class="rounded-md bg-warning/10 p-3">Gifts in this fund were given for one purpose. Ask the givers or your auditor before you use them for something else.</p><FormField v-slot="x" label="To" required :error="form.fields.value.to"><select :id="x.id" v-model="v.to" class="input"><option value="">Choose a fund</option><option v-for="o in f.others" :key="o.id" :value="o.id">{{ o.name }}</option></select></FormField><TextField v-model="v.amount" label="Amount" inputmode="decimal" required :error="form.fields.value.amount" /><TextField v-model="v.why" label="Why" required maxlength="300" :error="form.fields.value.why" /><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Move it</UButton></div></form></ModalDialog>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { post } from '../../core/api'
import { formatDate, formatMoney, today } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import type { Named } from './kit'
import { useSide } from './side'

/** The gifts of a claim, as a list for the tax office, and the money that came. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Line { id: string; number: string; date: string; name: string; address: string | null; amount: string }
const { data: c, refresh } = useSide<{ gifts: Line[]; accounts: Named[] }>('charity.claim', props.record.id, `/api/charity/claims/${props.record.id}`)
const v = ref({ account: '', date: today() })
watch(c, (x) => { if (x && !v.value.account) v.value.account = x.accounts[0]?.id ?? '' }, { immediate: true })
const form = useForm()
async function paid() {
  if (!(await form.submit(() => post(`/api/charity/claims/${props.record.id}/paid`, { accountId: v.value.account || null, date: v.value.date || null })))) return
  toast('In the books')
  await refresh()
}
// A cell that starts like a formula would be run by a spreadsheet, so it gets a quote in front.
const cell = (s: string) => `"${(/^[=+\-@\t\r]/.test(s) ? `'${s}` : s).replaceAll('"', '""').replace(/\s*\n\s*/g, ', ')}"`
function save() {
  const text = [['Gift', 'Day', 'Name', 'Address', 'Amount'], ...c.value!.gifts.map((g) => [g.number, g.date, g.name, g.address ?? '', String(g.amount)])].map((r) => r.map(cell).join(',')).join('\r\n')
  const a = document.createElement('a')
  a.href = URL.createObjectURL(new Blob(['\uFEFF', text], { type: 'text/csv' }))
  a.download = `${props.record.values.number}.csv`
  a.click()
  URL.revokeObjectURL(a.href)
}
</script>

<template>
  <section v-if="c" class="panel space-y-4 p-4 text-sm" aria-label="This claim"><h2 class="font-semibold">This claim</h2><ul v-if="c.gifts.length" class="max-h-80 divide-y divide-line overflow-y-auto"><li v-for="g in c.gifts" :key="g.id" class="flex justify-between gap-3 py-2"><span class="min-w-0"><RouterLink :to="`/r/charity.gift/${g.id}`" class="link break-words">{{ g.name }}</RouterLink><span class="block text-quiet">{{ formatDate(g.date) }}</span><span v-if="!g.address" class="block text-warning">No address yet</span></span><span class="shrink-0 tabular-nums">{{ formatMoney(g.amount) }}</span></li></ul>
    <UButton v-if="c.gifts.length" size="sm" color="neutral" variant="outline" icon="i-lucide-download" @click="save">Save the list</UButton>
    <form v-if="record.values.state === 'MADE'" class="space-y-3 border-t border-line pt-3" novalidate @submit.prevent="paid"><h3 class="font-medium">The tax office paid</h3><FormField v-slot="x" label="Into" :error="form.fields.value.accountId"><select :id="x.id" v-model="v.account" class="input"><option v-for="a in c.accounts" :key="a.id" :value="a.id">{{ a.name }}</option></select></FormField><TextField v-model="v.date" type="date" label="Day" :error="form.fields.value.date" /><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><UButton type="submit" size="sm" :loading="form.busy.value">Put it in the books</UButton></form></section>
</template>

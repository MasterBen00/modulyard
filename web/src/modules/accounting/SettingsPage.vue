<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post, put } from '../../core/api'
import { formatDate, formatMoney, today } from '../../core/format'
import FileButton from '../../core/ui/FileButton.vue'
import FormField from '../../core/ui/FormField.vue'
import TaxForms from './TaxForms.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import NamedLink from '../../core/records/NamedLink.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

interface Settings { ready: boolean; templates: { key: string; title: string; accounts: number; taxSource: string | null }[]; suggested: string; lockedUntil: string | null; roundTo: string | null; paymentDays: number; reminderDays: number[]; lateFeePercent: string | null; lateFeeDays: number; lateFeePost: boolean; taxByPayment: boolean; payOnline: boolean; payoutAccount: string | null }
interface Opening { lines: { row: number; account: string; contact: string | null; reference: string | null; debit: string; credit: string; problem: string | null }[]; debit: string; credit: string; problem: string | null; entryId: string | null }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['accounting-settings'], queryFn: () => get<Settings>('/api/accounting/settings') })
const refresh = () => client.invalidateQueries()
const form = useForm()
const template = ref('')
// The own country and the general one are enough for most, so the long list waits in a box.
const other = ref('')
const offered = computed(() => (data.value?.templates ?? []).filter((t) => ['general', data.value!.suggested, other.value].includes(t.key)))
const roundTo = ref('')
const paymentDays = ref('')
const reminderDays = ref('')
const lateFeePercent = ref('')
const lateFeeDays = ref('')
const lateFeePost = ref(false)
const payOnline = ref(true)
const taxByPayment = ref(false)
const payoutAccount = ref<string | null>(null)
watch(data, (s) => {
  if (!s) return
  template.value ||= s.suggested
  roundTo.value = s.roundTo ?? ''
  paymentDays.value = String(s.paymentDays)
  reminderDays.value = s.reminderDays.join(', ')
  lateFeePercent.value = s.lateFeePercent ?? ''
  lateFeeDays.value = String(s.lateFeeDays)
  lateFeePost.value = s.lateFeePost
  payOnline.value = s.payOnline
  taxByPayment.value = s.taxByPayment
  payoutAccount.value = s.payoutAccount
}, { immediate: true })
async function setUp() {
  if (!(await form.submit(() => post('/api/accounting/setup', { template: template.value })))) return
  toast('Accounting is ready')
  await refresh()
}
async function save() {
  const days = reminderDays.value.split(/[\s,]+/).filter(Boolean).map(Number)
  if (days.some((d) => !Number.isInteger(d))) return void (form.fields.value = { reminderDays: 'Write whole numbers with commas between them, such as 1, 7, 30.' })
  if (await form.submit(() => put('/api/accounting/settings', { roundTo: roundTo.value || null, paymentDays: Number(paymentDays.value), reminderDays: days, lateFeePercent: lateFeePercent.value || null, lateFeeDays: Number(lateFeeDays.value), lateFeePost: lateFeePost.value, payOnline: payOnline.value, taxByPayment: taxByPayment.value, payoutAccount: payoutAccount.value }))) toast('Saved')
  await client.invalidateQueries({ queryKey: ['accounting-settings'] })
}

const opening = useForm()
const day = ref(`${today().slice(0, 7)}-01`)
const file = ref<File | null>(null)
const preview = ref<Opening | null>(null)
const send = (saving: boolean) => opening.submit(async () => {
  const body = new FormData()
  body.append('file', file.value!)
  const answer = await post<Opening>(`/api/accounting/opening?date=${day.value}&save=${saving}`, body)
  if (!saving) return void (preview.value = answer)
  preview.value = null
  toast('Opening balances saved')
  await refresh()
})
function choose(event: Event) {
  const input = event.target as HTMLInputElement
  file.value = input.files?.[0] ?? null
  input.value = ''
  preview.value = null
  if (file.value) void send(false)
}
</script>

<template>
  <PageHeader title="Accounting settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data && !data.ready" class="panel max-w-2xl space-y-4 p-5 sm:p-6" novalidate @submit.prevent="setUp">
    <h2 class="font-semibold">Choose a chart of accounts</h2>
    <p class="text-sm text-quiet">This is the list of places money can be: bank, sales, rent and so on. You can add, rename and archive accounts later.</p>
    <label v-for="t in offered" :key="t.key" class="flex cursor-pointer items-start gap-3 rounded-lg border border-line p-4 has-checked:border-brand">
      <input v-model="template" type="radio" name="template" :value="t.key" class="mt-0.5 size-4 accent-brand" />
      <span class="min-w-0 text-sm"><span class="font-medium">{{ t.title }}</span><span class="block text-quiet">{{ t.accounts }} accounts{{ t.taxSource ? ', with tax rates. Check them before you use them.' : '. Add your own tax rates.' }}</span><span v-if="t.taxSource" class="mt-1 block break-words text-quiet">{{ t.taxSource }}</span></span>
    </label>
    <FormField v-slot="x" label="Another country"><select :id="x.id" class="input max-w-72" @change="other = ($event.target as HTMLSelectElement).value; template = other || data.suggested"><option value="">Choose…</option><option v-for="t in data.templates.filter((o) => o.key !== 'general' && o.key !== data!.suggested)" :key="t.key" :value="t.key">{{ t.title }}</option></select></FormField>
    <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Set up accounting</UButton>
  </form>
  <template v-else-if="data">
    <form class="panel grid max-w-4xl items-start gap-5 p-5 sm:grid-cols-3 sm:p-6" novalidate @submit.prevent="save">
      <TextField v-model="paymentDays" label="Days to pay" help="Used when a contact has none of its own." inputmode="numeric" :error="form.fields.value.paymentDays" />
      <TextField v-model="roundTo" label="Round totals to" help="Such as 1 or 0.05. Leave empty for no rounding." inputmode="decimal" :error="form.fields.value.roundTo" />
      <TextField v-model="reminderDays" label="Remind customers after" help="Days overdue, such as 1, 7, 30. Leave empty to send none." :error="form.fields.value.reminderDays" />
      <TextField v-model="lateFeePercent" label="Late fee, percent a month" help="Of what is still open. Leave empty for no fee. Your terms of sale must allow it." inputmode="decimal" :error="form.fields.value.lateFeePercent" />
      <TextField v-model="lateFeeDays" label="First late fee after" help="Days after the invoice was due." inputmode="numeric" :error="form.fields.value.lateFeeDays" />
      <label class="flex items-start gap-2 text-sm sm:pt-7"><input v-model="lateFeePost" type="checkbox" class="mt-0.5 size-4 accent-brand" /><span>Post late fees at once<span class="block text-quiet">Otherwise each one waits as a draft debit note.</span></span></label>
      <label class="flex items-start gap-2 text-sm sm:col-span-2"><input v-model="taxByPayment" type="checkbox" class="mt-0.5 size-4 accent-brand" /><span>Tax counts when an invoice or bill is paid<span class="block text-quiet">Often called cash accounting. Many countries allow it only for small companies, so ask your tax office first. It applies to tax returns made from now on.</span></span></label>
      <label class="flex items-start gap-2 text-sm sm:pt-7"><input v-model="payOnline" type="checkbox" class="mt-0.5 size-4 accent-brand" /><span>Customers may pay invoices online<span class="block text-quiet">Works once a payment service is connected under Connections.</span></span></label>
      <FormField v-slot="x" label="Payouts arrive in" help="The bank account your payment service sends the money to. Empty means your usual bank account." :error="form.fields.value.payoutAccount"><NamedLink :id="x.id" v-model="payoutAccount" link-to="accounting.account" where="kind=BANK" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad sm:col-span-full">{{ form.problem.value }}</p>
      <div class="sm:col-span-full"><UButton type="submit" :loading="form.busy.value">Save</UButton></div>
    </form>
    <section class="panel mt-6 max-w-4xl p-5 sm:p-6" aria-label="Opening balances">
      <h2 class="font-semibold">Opening balances</h2>
      <p class="mt-1 text-sm text-quiet">Moving from other software? Use a CSV or Excel file with the columns Account code, Debit and Credit. For each customer and supplier, also give Contact, Reference and Due date. You see everything before it is saved.</p>
      <div class="mt-4 flex flex-wrap items-end gap-3">
        <FormField v-slot="x" label="Balances on"><input :id="x.id" v-model="day" type="date" class="input" @change="preview = null" /></FormField>
        <FileButton label="Choose a file" accept=".csv,.xlsx" :busy="opening.busy.value" @change="choose" />
      </div>
      <p v-if="opening.problem.value" role="alert" class="mt-3 text-sm text-bad">{{ opening.fields.value.file ?? opening.problem.value }}</p>
      <template v-if="preview">
        <div class="mt-4 max-h-96 overflow-auto rounded-lg border border-line">
          <table class="table">
            <thead><tr><th>Row</th><th>Account</th><th>Contact</th><th class="text-right">Debit</th><th class="text-right">Credit</th></tr></thead>
            <tbody><tr v-for="l in preview.lines" :key="l.row" class="align-top"><td>{{ l.row }}</td><td>{{ l.account }}<span v-if="l.problem" class="block text-bad">{{ l.problem }}</span></td><td>{{ l.contact }}<span v-if="l.reference" class="block text-quiet">{{ l.reference }}</span></td>
              <td class="text-right tabular-nums">{{ Number(l.debit) ? formatMoney(l.debit) : '' }}</td><td class="text-right tabular-nums">{{ Number(l.credit) ? formatMoney(l.credit) : '' }}</td></tr></tbody>
          </table>
        </div>
        <p class="mt-3 text-sm">Debits {{ formatMoney(preview.debit) }}, credits {{ formatMoney(preview.credit) }}.</p>
        <p v-if="preview.problem" class="mt-1 text-sm text-bad">{{ preview.problem }}</p>
        <UButton v-else class="mt-3" :loading="opening.busy.value" @click="send(true)">Save balances for {{ formatDate(day) }}</UButton>
      </template>
    </section>
    <TaxForms />
  </template>
</template>

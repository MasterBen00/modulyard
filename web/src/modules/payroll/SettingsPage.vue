<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, post, put } from '../../core/api'
import { formatDate, today } from '../../core/format'
import { me } from '../../core/session'
import LinkInput from '../../core/records/LinkInput.vue'
import { records } from '../../core/records/client'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { useRefresh } from './payroll'

interface Settings { unusualPercent: string; attendanceFrom: string | null; dailyPays: string; hourlyPays: string; loanPercent: string; loanLeaves: string; lookBack: number; withClaims: boolean; payDays: number; smallestGroup: number; wageAccountId: string | null; festivalMost: number | null; piecesFrom: string | null }
interface Page { settings: Settings; start: { bangladesh: boolean; done: boolean; readOn: string; earliest: string } }
const refresh = useRefresh()
const { data, error } = useQuery({ queryKey: ['payroll', 'settings'], queryFn: () => get<Page>('/api/payroll/settings') })
const form = useForm()
const blank = { unusualPercent: '', attendanceFrom: '', dailyPays: 'MONTH', hourlyPays: 'MONTH', loanPercent: '', loanLeaves: '', lookBack: '', withClaims: true, payDays: '', smallestGroup: '', wageAccountId: null as string | null, festivalMost: '', piecesFrom: '' }
const values = ref({ ...blank })
const account = ref('')
watch(data, async (d) => {
  if (!d) return
  const s = d.settings
  values.value = { ...s, attendanceFrom: s.attendanceFrom ?? '', unusualPercent: String(s.unusualPercent), loanPercent: String(s.loanPercent), loanLeaves: String(s.loanLeaves), lookBack: String(s.lookBack), payDays: String(s.payDays), smallestGroup: String(s.smallestGroup), festivalMost: String(s.festivalMost ?? ''), piecesFrom: s.piecesFrom ?? '' }
  if (s.wageAccountId) account.value = (await records('accounting.account').get(s.wageAccountId).catch(() => null))?.record.values.name ?? 'Chosen account'
}, { immediate: true })
const number = (text: string) => text.replaceAll(',', '').trim() || null
const whole = (text: string) => { const n = Number(text); return Number.isInteger(n) && text.trim() ? n : -1 }
async function save() {
  const x = values.value
  if (await form.submit(() => put('/api/payroll/settings', { ...x, attendanceFrom: x.attendanceFrom || null, piecesFrom: x.piecesFrom || null, unusualPercent: number(x.unusualPercent), loanPercent: number(x.loanPercent), loanLeaves: number(x.loanLeaves), lookBack: whole(x.lookBack), payDays: whole(x.payDays), smallestGroup: whole(x.smallestGroup), festivalMost: x.festivalMost ? whole(x.festivalMost) : null }))) toast('Saved')
  await refresh()
}
const first = useForm()
const start = ref({ startsOn: `${today().slice(0, 7)}-01`, basicPercent: '', housePercent: '', medicalPercent: '' })
async function begin() {
  const s = start.value
  if (await first.submit(() => post('/api/payroll/start', { startsOn: s.startsOn || null, basicPercent: number(s.basicPercent), housePercent: number(s.housePercent), medicalPercent: number(s.medicalPercent) }))) toast('Your pay structure is ready')
  await refresh()
}
const pages = [['/r/payroll.structure', 'Pay structures'], ['/r/payroll.structure_use', 'Structures in use'], ['/r/payroll.rate', 'Rates'], ['/r/payroll.input_kind', 'Kinds of extra'], ['/r/payroll.tax_rule', 'Income tax rules'], ['/r/payroll.tax_group', 'Tax groups'], ['/r/payroll.tax_profile', 'Tax profiles']]
</script>

<template>
  <PageHeader title="Payroll settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <div v-else-if="!data" aria-label="Loading"><USkeleton class="h-72 max-w-2xl rounded-xl" /></div>
  <div v-else class="max-w-2xl space-y-6">
    <form v-if="!data.start.done" class="panel space-y-5 p-5 sm:p-6" novalidate @submit.prevent="begin">
      <div v-if="data.start.bangladesh"><h2 class="font-semibold">Start with the rules of Bangladesh</h2><p class="mt-1 text-sm text-quiet">This makes a pay structure from the Labour Act 2006 and the income tax rules for 2026-27. We read them on {{ formatDate(data.start.readOn) }}. Each rate says where it comes from. Have a professional review everything before you pay anybody with it.</p></div>
      <div v-else><h2 class="font-semibold">Start with a simple structure</h2><p class="mt-1 text-sm text-quiet">One line that pays the wage of the contract. Add your own allowances, deductions and tax rules after that.</p></div>
      <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
        <TextField v-model="start.startsOn" label="From" type="date" :error="first.fields.value.startsOn" />
        <template v-if="data.start.bangladesh">
          <TextField v-model="start.basicPercent" label="Basic pay, percent of the wage" inputmode="decimal" :error="first.fields.value.basicPercent" help="Your own agreement. The law sets no single figure for every trade." />
          <TextField v-model="start.housePercent" label="House rent, percent of basic pay" inputmode="decimal" :error="first.fields.value.housePercent" />
          <TextField v-model="start.medicalPercent" label="Medical, percent of basic pay" inputmode="decimal" :error="first.fields.value.medicalPercent" help="What is left of the wage becomes other allowances." />
        </template>
      </div>
      <p v-if="first.problem.value && !Object.keys(first.fields.value).length" role="alert" class="text-sm text-bad">{{ first.problem.value }}</p>
      <UButton type="submit" :loading="first.busy.value">Make this structure</UButton>
    </form>

    <form class="panel divide-y divide-line [&>*]:p-5 sm:[&>*]:p-6" novalidate @submit.prevent="save">
      <div class="space-y-4">
        <h2 class="font-semibold">Attendance and periods</h2>
        <TextField v-model="values.attendanceFrom" label="Attendance counts from" type="date" class="max-w-48" :error="form.fields.value.attendanceFrom" help="Days before this, or all days when it is empty, count as worked as planned. Leave always counts." />
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <FormField v-slot="x" label="Daily wages are paid" :error="form.fields.value.dailyPays"><select :id="x.id" v-model="values.dailyPays" class="input"><option value="MONTH">Each month</option><option value="WEEK">Each week</option></select></FormField>
          <FormField v-slot="x" label="Hourly wages are paid" :error="form.fields.value.hourlyPays"><select :id="x.id" v-model="values.hourlyPays" class="input"><option value="MONTH">Each month</option><option value="WEEK">Each week</option></select></FormField>
        </div>
        <TextField v-if="me?.modules.includes('manufacturing')" v-model="values.piecesFrom" label="Pay for pieces made from" type="date" class="max-w-48" :error="form.fields.value.piecesFrom" help="Each run then adds what people earned with bundles since that day and were not paid yet. Choose a day after the last piece pay that you entered by hand. Empty: you enter it yourself." />
        <TextField v-model="values.lookBack" label="Look for corrections in the last months" class="max-w-24" inputmode="numeric" :error="form.fields.value.lookBack" help="Each run works out these months again and pays or takes the difference." />
      </div>
      <div class="space-y-4">
        <h2 class="font-semibold">Checks</h2>
        <TextField v-model="values.unusualPercent" label="Warn when net pay changes by more than, percent" class="max-w-24" inputmode="decimal" :error="form.fields.value.unusualPercent" />
        <TextField v-model="values.payDays" label="Wages must be paid within, days after the period" class="max-w-24" inputmode="numeric" :error="form.fields.value.payDays" />
        <TextField v-model="values.festivalMost" label="Festival bonuses in a year, at most" class="max-w-24" inputmode="numeric" :error="form.fields.value.festivalMost" help="A run warns about more than this. Empty means that nobody counts them." />
      </div>
      <div class="space-y-4">
        <h2 class="font-semibold">Loans and expenses</h2>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <TextField v-model="values.loanPercent" label="Loans take at most, percent of pay" inputmode="decimal" :error="form.fields.value.loanPercent" help="Of what is left after other deductions." />
          <TextField v-model="values.loanLeaves" label="And always leave at least" inputmode="decimal" :error="form.fields.value.loanLeaves" />
        </div>
        <label class="flex items-start gap-2.5 text-sm font-medium"><input v-model="values.withClaims" type="checkbox" class="mt-0.5" />Pay back approved expense claims with the wages</label>
      </div>
      <div class="space-y-4">
        <h2 class="font-semibold">Accounting</h2>
        <FormField v-slot="x" label="Account for wage costs" :error="form.fields.value.wageAccountId" help="Empty: the account Salaries."><LinkInput :id="x.id" v-model="values.wageAccountId" link-to="accounting.account" where="kind=EXPENSE" :label="account" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
        <TextField v-model="values.smallestGroup" label="A department needs at least this many people for a line of its own" class="max-w-24" inputmode="numeric" :error="form.fields.value.smallestGroup" help="Costs go to the cost centre with the same name as the department. With one person, everybody who sees the books could read their pay." />
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Save</UButton>
      </div>
    </form>
    <section class="panel p-5 sm:p-6" aria-label="More to set up"><h2 class="font-semibold">More to set up</h2><ul class="mt-3 grid grid-cols-1 gap-2 text-sm sm:grid-cols-2"><li v-for="[to, title] in pages" :key="to"><RouterLink :to="to!" class="link">{{ title }}</RouterLink></li></ul></section>
  </div>
</template>

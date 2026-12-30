<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { download, get, post, put } from '../../core/api'
import { formatDate, formatMoney, formatNumber, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import MorePanel from '../../core/records/MorePanel.vue'
import RecordSide from '../../core/records/RecordSide.vue'
import { records, type RecordOf } from '../../core/records/client'
import { typesQuery, type Rec } from '../../core/records/types'
import { can, me } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { difference, range, SALARY, together, useRefresh, type Compared, type Overview } from './payroll'
import StateBadge from './StateBadge.vue'
import TransferPanel from './TransferPanel.vue'

const props = defineProps<{ id: string }>()
const router = useRouter()
const refresh = useRefresh()
const base = `/api/payroll/runs/${props.id}`
const { data: types } = useQuery(typesQuery)
const type = computed(() => types.value?.find((t) => t.key === 'payroll.run'))
const { data: one, error } = useQuery({ queryKey: ['record', 'payroll.run', props.id], queryFn: () => records('payroll.run').get(props.id), retry: false })
const maySlips = can('payroll.payslip.view')
const { data: about } = useQuery({ queryKey: ['payroll', 'run', props.id], queryFn: () => get<Overview>(base), enabled: maySlips, retry: false })
const run = computed(() => one.value?.record as RecordOf<'payroll.run'> | undefined)
const v = computed(() => run.value!.values)
const state = computed(() => v.value.state ?? 'DRAFT')
const mayEdit = computed(() => can('payroll.run.edit') && !run.value?.archived)
const draft = computed(() => state.value === 'DRAFT' && mayEdit.value)
const fullScope = (permission: string) => can(permission) && (me.value?.owner || me.value?.permissions[permission] === 'ALL')
const mayReview = computed(() => !!run.value && ['APPROVED', 'PAID'].includes(state.value)
  && can('payroll.run.pay') && fullScope(SALARY) && fullScope('payroll.payslip.view'))
const mayExport = computed(() => mayReview.value && fullScope('hr.bank.view'))
interface PaymentReview { approvedNet: string; netPaid: string; outstanding: string }
const { data: payment, error: paymentError } = useQuery({
  queryKey: ['payroll', 'payment-review', props.id],
  queryFn: () => get<PaymentReview>(`${base}/payment-review`),
  enabled: mayReview,
  retry: false,
})

const compared = ref<Compared>()
const place = computed(() => ({ DRAFT: v.value.workedAt ? 1 : 0, WAITING: 2, APPROVED: 3, PAID: 4 })[state.value])
const steps = ['Work out', 'Check', 'Approve', 'Pay']
const figures = computed(() => [['Net pay', v.value.net], ['Earnings', v.value.earnings], ['Expenses paid back', v.value.paidBack], ['Deductions', v.value.deductions], ['Income tax in them', v.value.tax], ['Wage cost', v.value.cost]].filter(([t, n]) => n !== undefined && n !== null && (t !== 'Expenses paid back' || Number(n))))
const names = computed(() => new Map([...(about.value?.people ?? []).map((p) => [p.employeeId, p.name] as const), ...(compared.value?.people ?? []).map((p) => [p.employeeId, p.name] as const)]))
const slipOf = (employee: string) => about.value?.people.find((p) => p.employeeId === employee)?.slipId
const warnings = computed(() => together(about.value?.warnings ?? [], (id) => names.value.get(id) ?? others.value[id] ?? 'Somebody'))

/** Somebody whose pay could not be worked out has no payslip, so their name comes from their card. */
const missing = computed(() => [...new Set((about.value?.warnings ?? []).map((w) => w.employeeId).filter((id): id is string => !!id && !names.value.has(id)))])
const { data: cards } = useQuery({ queryKey: computed(() => ['payroll', 'names', missing.value]), queryFn: () => Promise.all(missing.value.map((id) => records('hr.employee').get(id))), enabled: computed(() => missing.value.length > 0 && can('hr.employee.view')) })
const others = computed<Record<string, string>>(() => Object.fromEntries((cards.value ?? []).map((c) => [c.record.id, c.record.values.name ?? ''])))

const busy = ref('')
async function step(name: string, body: unknown = {}, done?: string) {
  busy.value = name
  const worked = await attempt(() => post(`${base}/${name}`, body), done)
  busy.value = ''
  compared.value = undefined
  await refresh()
  return worked
}
async function showAmounts() {
  busy.value = 'amounts'
  await attempt(async () => { compared.value = await post<Compared>(`${base}/amounts`) })
  busy.value = ''
}
const rows = computed(() => compared.value?.people ?? (about.value?.people ?? []).map((p) => ({ ...p, net: null, before: null })))
const change = (now: string | null, before: string | null) => { const d = difference(now, before); return `${d > 0 ? '+' : d < 0 ? '−' : ''}${formatMoney(String(Math.abs(d)))}` }
async function bankFile() {
  busy.value = 'bank'
  await attempt(() => download('POST', `${base}/bank-file`, {}, `${v.value.name}.csv`))
  busy.value = ''
}

type Dialog = 'edit' | 'send' | 'refuse' | 'pay' | 'skip'
const dialog = ref<Dialog | null>(null)
const form = useForm()
const values = ref({ on: today(), bankId: null as string | null, reference: '', note: '', looked: false, employeeId: null as string | null, person: '', reason: '', later: true, payOn: '', bookOn: '', festival: '', corrections: false, claims: false })
function open(kind: Dialog, employee?: { id: string; name: string }) {
  values.value = { on: today(), bankId: null, reference: '', note: kind === 'edit' ? v.value.note ?? '' : '', looked: false, employeeId: employee?.id ?? null, person: employee?.name ?? '', reason: '', later: true, payOn: v.value.payOn ?? '', bookOn: v.value.bookOn ?? '', festival: v.value.festivalPercent ?? '', corrections: !!v.value.corrections, claims: !!v.value.claims }
  form.problem.value = ''
  form.fields.value = {}
  dialog.value = kind
}
const titles: Record<Dialog, string> = { edit: 'Dates and bonus', send: 'Send for approval', refuse: 'Do not approve', pay: 'Mark as paid', skip: 'Leave somebody out' }
async function send() {
  const x = values.value
  const worked = await form.submit(() => {
    switch (dialog.value) {
      case 'edit': return put(`/api/records/payroll.run/${props.id}`, { version: run.value!.version, values: { payOn: x.payOn || null, bookOn: x.bookOn || null, festivalPercent: String(x.festival).trim() || null, note: x.note || null, ...(extra.value && { corrections: x.corrections, claims: x.claims }) } })
      case 'send': return post(`${base}/submit`, { looked: x.looked || !warnings.value.length })
      case 'refuse': return post(`${base}/refuse`, { note: x.note })
      case 'pay': return post(`${base}/pay`, { on: x.on, bankId: x.bankId, reference: x.reference || null })
      default: return post(`${base}/skip`, { employeeId: x.employeeId, reason: x.reason, later: x.later })
    }
  })
  if (!worked) return
  toast(dialog.value === 'skip' ? 'Left out. Work out the run again.' : 'Saved')
  dialog.value = null
  compared.value = undefined
  await refresh()
}
async function archive() {
  if (await attempt(() => post(`/api/records/payroll.run/${props.id}/archive`), 'Archived')) { await refresh(); await router.push('/r/payroll.run') }
}
const extra = computed(() => v.value.pays === 'EXTRA')
const facts = computed(() => [[extra.value ? 'For the day' : 'Period', extra.value ? formatDate(v.value.startsOn) : range(v.value.startsOn!, v.value.endsOn!)], ['Also pays', extra.value ? [v.value.corrections && 'corrections', v.value.claims && 'expense claims'].filter(Boolean).join(', ') : ''], ['Pay on', formatDate(v.value.payOn)], ['Date in the books', formatDate(v.value.bookOn)], ['Festival bonus', v.value.festivalPercent ? `${formatNumber(v.value.festivalPercent)}% of basic pay` : ''],
  ['Worked out by', run.value!.labels.workedById], ['Sent by', run.value!.labels.sentById], ['Approved by', run.value!.labels.approvedById], ['Paid on', formatDate(v.value.paidOn)], ['Paid from', run.value!.labels.bankAccountId], ['Payment reference', v.value.payReference], ['Note', v.value.note]].filter(([, x]) => x))
</script>

<template>
  <p v-if="error" role="alert" class="panel p-5">{{ error.message }} <RouterLink to="/r/payroll.run" class="link">Back to pay runs</RouterLink></p>
  <div v-else-if="!run || !type" class="space-y-6" aria-label="Loading"><USkeleton class="h-8 w-64" /><USkeleton class="h-72 rounded-xl" /></div>
  <template v-else>
    <PageHeader :title="v.name ?? 'Pay run'" :back="{ to: '/r/payroll.run', title: 'Pay runs' }">
      <template #beside><StateBadge :state /><UBadge v-if="run.archived" color="neutral" variant="outline" class="rounded-full">Archived</UBadge></template>
      <template v-if="draft">
        <UButton color="neutral" variant="outline" icon="i-lucide-pencil" @click="open('edit')">Dates and bonus</UButton>
        <UButton v-if="can(SALARY)" :color="v.workedAt ? 'neutral' : 'primary'" :variant="v.workedAt ? 'outline' : 'solid'" icon="i-lucide-calculator" :loading="busy === 'work-out'" @click="step('work-out', {}, 'Worked out')">{{ v.workedAt ? 'Work out again' : 'Work out' }}</UButton>
        <UButton v-if="v.workedAt" icon="i-lucide-send" :disabled="!!about?.stops || !!busy" :title="about?.stops ? 'Put right what is marked in red first' : undefined" @click="open('send')">Send for approval</UButton>
      </template>
      <template v-else-if="state === 'WAITING'">
        <UButton v-if="mayEdit" color="neutral" variant="outline" icon="i-lucide-undo-2" :loading="busy === 'take-back'" @click="step('take-back', {}, 'Taken back')">Take back</UButton>
        <template v-if="about?.mayApprove"><UButton color="neutral" variant="outline" @click="open('refuse')">Do not approve</UButton><UButton icon="i-lucide-check" :loading="busy === 'approve'" @click="step('approve', {}, 'Approved')">Approve</UButton></template>
      </template>
      <template v-else-if="can('payroll.run.pay')">
        <UButton v-if="mayExport" color="neutral" variant="outline" icon="i-lucide-download" :loading="busy === 'bank'" @click="bankFile">Bank file</UButton>
        <UButton v-if="state === 'APPROVED'" icon="i-lucide-banknote" @click="open('pay')">Mark as paid</UButton>
      </template>
    </PageHeader>

    <ol class="panel mb-6 grid grid-cols-4 text-center text-xs sm:text-sm" aria-label="Steps">
      <li v-for="(s, i) in steps" :key="s" class="flex flex-col items-center gap-1.5 px-1 py-3 sm:flex-row sm:justify-center sm:gap-2.5" :class="i > place && 'text-quiet'" :aria-current="i === place ? 'step' : undefined">
        <span class="grid size-6 shrink-0 place-items-center rounded-full border text-xs font-medium" :class="i < place ? 'border-brand bg-brand text-white dark:text-black' : i === place ? 'border-brand text-brand' : 'border-edge'"><UIcon v-if="i < place" name="i-lucide-check" class="size-3.5" /><template v-else>{{ i + 1 }}</template></span>{{ s }}
      </li>
    </ol>

    <div class="grid grid-cols-1 items-start gap-6 xl:grid-cols-[minmax(0,1fr)_23rem]">
      <div class="min-w-0 space-y-6">
        <p v-if="state === 'WAITING' && v.asked" class="panel px-5 py-3 text-sm">The people named in the approval rules were asked. They answer on their home page.</p>
        <p v-else-if="state === 'WAITING' && !about?.mayApprove" class="panel px-5 py-3 text-sm">Somebody else who may approve pay runs has to look at this. Whoever made a run does not approve it.</p>
        <dl v-if="figures.length" class="panel grid grid-cols-2 gap-px overflow-hidden bg-line sm:grid-cols-3" aria-label="Totals">
          <div v-for="[title, n] in figures" :key="title!" class="bg-panel px-5 py-4"><dt class="text-sm text-quiet">{{ title }}</dt><dd class="mt-0.5 text-lg font-semibold break-words tabular-nums sm:text-xl">{{ formatMoney(n) }}</dd></div>
          <div v-if="figures.length % 2" class="bg-panel sm:hidden" aria-hidden="true" /><div v-if="figures.length === 5" class="hidden bg-panel sm:block" aria-hidden="true" />
        </dl>
        <section v-if="mayReview" class="panel space-y-3 p-5" aria-label="Payment review">
          <h2 class="font-semibold">Payment review</h2>
          <p v-if="paymentError" role="alert" class="text-sm text-bad">{{ paymentError.message }}</p>
          <dl v-else-if="payment" class="grid gap-3 text-sm sm:grid-cols-3">
            <div><dt class="text-quiet">Approved net pay</dt><dd class="font-semibold tabular-nums">{{ formatMoney(payment.approvedNet) }}</dd></div>
            <div><dt class="text-quiet">Net paid in the books</dt><dd class="font-semibold tabular-nums">{{ formatMoney(payment.netPaid) }}</dd></div>
            <div><dt class="text-quiet">Wages still owed</dt><dd class="font-semibold tabular-nums">{{ formatMoney(payment.outstanding) }}</dd></div>
          </dl>
          <USkeleton v-else class="h-10 w-full" />
        </section>
        <UEmpty v-if="!v.workedAt" icon="i-lucide-calculator" title="Nothing is worked out yet" description="Working out makes trial payslips from the contracts, attendance, leave and extras in HR and Payroll. You can do it as often as you like: nothing is paid and nobody is told." />
        <section v-if="warnings.length" class="panel" aria-label="Warnings">
          <h2 class="border-b border-line px-5 py-3 font-semibold">Please look at</h2>
          <ul class="divide-y divide-line text-sm">
            <li v-for="w in warnings" :key="w.text" class="flex gap-3 px-5 py-3">
              <UIcon :name="w.level === 'STOP' ? 'i-lucide-octagon-alert' : 'i-lucide-triangle-alert'" class="mt-0.5 size-4 shrink-0" :class="w.level === 'STOP' ? 'text-bad' : 'text-warning'" />
              <div class="min-w-0 space-y-1"><p class="break-words"><span v-if="w.level === 'STOP'" class="font-medium text-bad">Must be put right: </span>{{ w.text }}</p>
                <p v-if="w.people.length" class="flex flex-wrap gap-x-3 gap-y-1"><template v-for="p in w.people" :key="p.id"><RouterLink :to="slipOf(p.id) ? `/r/payroll.payslip/${slipOf(p.id)}?open=1` : `/r/hr.employee/${p.id}`" class="link">{{ p.name }}</RouterLink><button v-if="draft && w.level === 'STOP'" type="button" class="text-quiet underline underline-offset-4 hover:text-ink" @click="open('skip', p)">Leave {{ p.name }} out</button></template></p></div>
            </li>
          </ul>
        </section>
        <p v-else-if="about && !about.warnings && about.stops + about.looks" class="panel px-5 py-3 text-sm">There are {{ about.stops + about.looks }} warnings. Your role does not show them, as they can say what somebody earns.</p>

        <section v-if="about && rows.length" class="panel" aria-label="People">
          <div class="flex flex-wrap items-center justify-between gap-2 border-b border-line px-5 py-3"><h2 class="font-semibold">{{ rows.length }} {{ rows.length === 1 ? 'person' : 'people' }}</h2>
            <UButton v-if="can(SALARY) && !compared" size="sm" color="neutral" variant="outline" icon="i-lucide-eye" :loading="busy === 'amounts'" title="Each person can see that you looked" @click="showAmounts">Show amounts</UButton></div>
          <div class="overflow-x-auto"><table class="table">
            <thead><tr><th scope="col">Name</th><th v-if="!compared" scope="col" class="hidden sm:table-cell">Department</th><th v-if="!compared" scope="col">Payslip</th><template v-if="compared"><th scope="col" class="text-right">Net pay</th><th scope="col" class="hidden text-right sm:table-cell">{{ about.previous ? 'Last time' : 'Before' }}</th><th scope="col" class="text-right">Change</th></template><th v-if="draft" scope="col" class="w-0"><span class="sr-only">Leave out</span></th></tr></thead>
            <tbody><tr v-for="p in rows" :key="p.employeeId">
              <td class="min-w-32 font-medium"><RouterLink v-if="p.slipId && can(SALARY)" :to="`/r/payroll.payslip/${p.slipId}?open=1`" class="link">{{ p.name }}</RouterLink><template v-else>{{ p.name }}</template></td>
              <template v-if="'number' in p"><td class="hidden sm:table-cell">{{ p.department }}</td><td class="text-quiet">{{ p.number === 'Draft' ? 'Trial' : p.number }}</td></template>
              <template v-else><td class="text-right tabular-nums">{{ p.net === null ? 'Not paid' : formatMoney(p.net) }}</td><td class="hidden text-right text-quiet tabular-nums sm:table-cell">{{ p.before === null ? 'New' : formatMoney(p.before) }}</td><td class="text-right tabular-nums" :class="!difference(p.net, p.before) && 'text-quiet'">{{ change(p.net, p.before) }}</td></template>
              <td v-if="draft" class="py-1.5!"><UButton v-if="p.slipId" size="sm" color="neutral" variant="ghost" icon="i-lucide-user-round-x" :aria-label="`Leave ${p.name} out`" :title="`Leave ${p.name} out`" @click="open('skip', { id: p.employeeId, name: p.name })" /></td>
            </tr></tbody>
          </table></div>
        </section>

        <section v-if="compared" class="panel" aria-label="Comparison">
          <h2 class="border-b border-line px-5 py-3 font-semibold">{{ about?.previous ? `Compared with ${about.previous.name}` : 'Totals by line' }}</h2>
          <div class="overflow-x-auto"><table class="table">
            <thead><tr><th scope="col">Line</th><th scope="col" class="text-right">Now</th><th scope="col" class="hidden text-right sm:table-cell">Last time</th><th scope="col" class="text-right">Change</th></tr></thead>
            <tbody><tr v-for="l in compared.lines" :key="l.kind + l.title"><td><span class="block min-w-28 break-words">{{ l.title }}</span><span v-if="l.kind !== 'EARNING'" class="block text-quiet">{{ l.kind === 'DEDUCTION' ? 'Deduction' : 'Employer cost' }}</span></td><td class="text-right tabular-nums">{{ formatMoney(l.amount) }}</td><td class="hidden text-right text-quiet tabular-nums sm:table-cell">{{ formatMoney(l.before) }}</td><td class="text-right tabular-nums" :class="!difference(l.amount, l.before) && 'text-quiet'">{{ change(l.amount, l.before) }}</td></tr></tbody>
          </table></div>
        </section>

        <TransferPanel v-if="state === 'PAID' && about && maySlips && can(SALARY) && can('payroll.run.pay')" :run="id"
          :people="about.people" :paid-on="v.paidOn" />

        <section v-if="about?.skipped.length" class="panel" aria-label="Left out">
          <h2 class="border-b border-line px-5 py-3 font-semibold">Left out of this run</h2>
          <ul class="divide-y divide-line text-sm"><li v-for="s in about.skipped" :key="s.employeeId" class="flex items-center gap-3 px-5 py-3"><span class="min-w-0 flex-1"><span class="block font-medium">{{ s.name }}</span><span class="block break-words text-quiet">{{ s.reason }}. {{ s.later ? 'The next run pays this.' : 'Paid in another way.' }}</span></span><UButton v-if="draft" size="sm" color="neutral" variant="outline" :aria-label="`Take ${s.name} in again`" @click="step('take-in', { employeeId: s.employeeId }, 'Taken in. Work out the run again.')">Take in again</UButton></li></ul>
        </section>
      </div>

      <div class="min-w-0 space-y-6">
        <section class="panel p-5 text-sm" aria-label="About this run">
          <h2 class="font-semibold">About this run</h2>
          <dl class="mt-3 space-y-2"><div v-for="[title, x] in facts" :key="title!" class="flex justify-between gap-4"><dt class="shrink-0 text-quiet">{{ title }}</dt><dd class="min-w-0 text-right break-words">{{ x }}</dd></div></dl>
          <p v-if="v.entryId || v.payEntryId" class="mt-3 flex flex-wrap gap-x-4 gap-y-1 border-t border-line pt-3"><RouterLink v-if="v.entryId" :to="`/r/accounting.entry/${v.entryId}`" class="link">Entry in the books</RouterLink><RouterLink v-if="v.payEntryId" :to="`/r/accounting.entry/${v.payEntryId}`" class="link">Entry of the payment</RouterLink></p>
          <div v-if="draft" class="mt-3 flex flex-wrap gap-x-4 gap-y-1 border-t border-line pt-3"><button type="button" class="link" @click="open('skip')">Leave somebody out</button><button v-if="type.canArchive" type="button" class="link" @click="archive">Archive this trial</button></div>
        </section>
        <MorePanel :type :record="(run as unknown as Rec)" @changed="refresh" />
        <RecordSide :type :id />
      </div>
    </div>

    <ModalDialog v-if="dialog" :title="titles[dialog]" @close="dialog = null">
      <form class="space-y-4" novalidate @submit.prevent="send">
        <template v-if="dialog === 'edit'">
          <TextField v-model="values.payOn" label="Pay on" type="date" :error="form.fields.value.payOn" />
          <TextField v-model="values.bookOn" label="Date in the books" type="date" :error="form.fields.value.bookOn" />
          <TextField v-model="values.festival" label="Festival bonus, percent" inputmode="decimal" :error="form.fields.value.festivalPercent" help="Empty when there is no festival bonus in this run. Your pay structure says percent of what." />
          <template v-if="extra">
            <label class="flex items-start gap-2.5 text-sm"><input v-model="values.corrections" type="checkbox" class="mt-0.5" />Also pay corrections of earlier runs</label>
            <label class="flex items-start gap-2.5 text-sm"><input v-model="values.claims" type="checkbox" class="mt-0.5" />Also pay back approved expense claims</label>
          </template>
          <FormField v-slot="x" label="Note" :error="form.fields.value.note"><textarea :id="x.id" v-model="values.note" class="input min-h-20" /></FormField>
        </template>
        <template v-else-if="dialog === 'send'">
          <p class="text-sm">After approval this run never changes again. Later corrections go into the next run by themselves.</p>
          <div v-if="about && about.stops + about.looks"><label class="flex items-start gap-2.5 text-sm font-medium"><input v-model="values.looked" type="checkbox" class="mt-0.5" />I looked at the warnings, and they are fine</label><p v-if="form.fields.value.looked" role="alert" class="mt-1 text-sm text-bad">{{ form.fields.value.looked }}</p></div>
        </template>
        <FormField v-else-if="dialog === 'refuse'" v-slot="x" label="Why" :error="form.fields.value.note"><textarea :id="x.id" v-model="values.note" class="input min-h-20" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <template v-else-if="dialog === 'pay'">
          <p v-if="v.net" class="text-sm">Net pay: <span class="font-semibold tabular-nums">{{ formatMoney(v.net) }}</span></p>
          <TextField v-model="values.on" label="Paid on" type="date" :error="form.fields.value.on" />
          <FormField v-slot="x" label="Paid from" :error="form.fields.value.bankId"><LinkInput :id="x.id" v-model="values.bankId" link-to="accounting.account" where="kind=BANK" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
          <TextField v-model="values.reference" label="Payment reference" :error="form.fields.value.reference" />
        </template>
        <template v-else>
          <p v-if="values.person" class="text-sm font-medium">{{ values.person }}</p>
          <FormField v-else v-slot="x" label="Employee" :error="form.fields.value.employeeId"><LinkInput :id="x.id" v-model="values.employeeId" link-to="hr.employee" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
          <TextField v-model="values.reason" label="Why" :error="form.fields.value.reason" />
          <fieldset class="space-y-2 text-sm"><legend class="mb-1 font-medium">Their pay for this period</legend><label class="flex items-center gap-2.5"><input v-model="values.later" type="radio" :value="true" />goes into the next run</label><label class="flex items-center gap-2.5"><input v-model="values.later" type="radio" :value="false" />was paid in another way, or is not owed</label></fieldset>
        </template>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">{{ dialog === 'send' ? 'Send' : 'Save' }}</UButton>
      </form>
    </ModalDialog>
  </template>
</template>

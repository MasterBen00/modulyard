<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { post } from '../../core/api'
import { formatDate, formatMoney, formatNumber } from '../../core/format'
import { listWith } from '../../core/records/address'
import { can, company } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'

interface Answer {
  name: string; joinedOn: string; leftOn: string; rule: string | null; source: string | null; years: number; months: number; noticeDays: number; noticeMissing: string; leaveDays: string; wageDay: string; basicDay: string
  leave: { leaveTypeId: string; name: string; days: string }[]; lines: { kind: string; title: string; adds: boolean; amount: string; how: string }[]; total: string; loans: string; date: string; added: boolean
}
const route = useRoute()
const client = useQueryClient()
const id = route.params.id as string
const base = `/api/payroll/leaving/${id}`
const reasons = { RESIGNED: 'They resign', ENDED: 'The company lets them go', REDUNDANT: 'Their work is not needed any more', HEALTH: 'They cannot work for health reasons', MISCONDUCT: 'Dismissed for misconduct', SERIOUS: 'Dismissed for theft, fraud or violence', RETIRED: 'They retire', DIED: 'They died' }
const reason = ref('')
const answer = ref<Answer>()
const own = ref({ noticeMissing: '', leaveDays: '', wageDay: '', basicDay: '', date: '' })
const form = useForm()
const withNotice = computed(() => ['RESIGNED', 'ENDED', 'REDUNDANT'].includes(reason.value))
const wish = () => ({ reason: reason.value || null, ...Object.fromEntries(Object.entries(own.value).map(([k, v]) => [k, v || null])) })
function show(a: Answer) {
  answer.value = a
  own.value = { noticeMissing: String(Number(a.noticeMissing)), leaveDays: String(Number(a.leaveDays)), wageDay: String(Number(a.wageDay)), basicDay: String(Number(a.basicDay)), date: a.date }
}
const work = () => form.submit(async () => show(await post<Answer>(base, wish())))
/** Another reason has other rules, so everything starts from them again. */
async function choose() {
  own.value = { noticeMissing: '', leaveDays: '', wageDay: '', basicDay: '', date: '' }
  await work()
}
async function add() {
  if (!(await form.submit(async () => show(await post<Answer>(`${base}/add`, wish()))))) return
  toast('Added to their last pay')
  await client.invalidateQueries({ queryKey: ['list'] })
}
const ready = () => attempt(() => post('/api/payroll/leaving-rules'), 'Added. Have a professional review them.').then((ok) => { if (ok) void choose() })
</script>

<template>
  <PageHeader :title="answer ? `Final settlement of ${answer.name}` : 'Final settlement'" note="What they still get, and what they owe. It is paid with their last pay run." :back="{ to: `/r/hr.employee/${id}`, title: 'Employee' }" />
  <div class="grid items-start gap-6 lg:grid-cols-2">
    <form class="panel space-y-4 p-5" novalidate @submit.prevent="work">
      <FormField v-slot="x" label="Why do they leave?" required><select :id="x.id" v-model="reason" class="input" @change="choose"><option value="" disabled>Choose</option><option v-for="(title, key) in reasons" :key="key" :value="key">{{ title }}</option></select></FormField>
      <template v-if="answer && reason">
        <p class="text-sm text-quiet">With us from {{ formatDate(answer.joinedOn) }} to {{ formatDate(answer.leftOn) }}: {{ answer.years }} years and {{ answer.months }} months.</p>
        <TextField v-if="withNotice" v-model="own.noticeMissing" label="Days of notice that are missing" inputmode="decimal" :help="answer.noticeDays ? `The rule asks for ${answer.noticeDays} days. Enter how many of them ${reason === 'RESIGNED' ? 'they' : 'the company'} did not give.` : undefined" />
        <TextField v-model="own.leaveDays" label="Days of unused leave to pay" inputmode="decimal" :help="answer.leave.length ? `Left: ${answer.leave.map((l) => `${formatNumber(l.days)} ${l.name}`).join(', ')}` : 'No paid leave is left.'" />
        <div class="grid gap-4 sm:grid-cols-2">
          <TextField v-model="own.wageDay" label="One day of their whole pay" inputmode="decimal" help="For unused leave" />
          <TextField v-model="own.basicDay" label="One day of their basic pay" inputmode="decimal" help="For leaving pay and notice" />
        </div>
        <TextField v-model="own.date" type="date" label="Pay it with the run that holds" :error="form.fields.value.date" />
        <UButton type="submit" color="neutral" variant="outline" :disabled="form.busy.value">Work it out again</UButton>
      </template>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    </form>
    <section v-if="answer && reason" class="panel p-5 text-sm" aria-label="Settlement">
      <h2 class="font-semibold">Settlement</h2>
      <dl class="mt-3 divide-y divide-line">
        <div v-for="l in answer.lines" :key="l.kind" class="flex justify-between gap-4 py-2"><dt class="min-w-0">{{ l.title }}<span class="block text-quiet">{{ l.how }}</span></dt><dd class="shrink-0 font-medium tabular-nums">{{ l.adds ? '' : '−' }}{{ formatMoney(l.amount) }}</dd></div>
        <div class="flex justify-between gap-4 py-2 font-semibold"><dt>Together</dt><dd class="tabular-nums">{{ formatMoney(answer.total) }}</dd></div>
      </dl>
      <p v-if="Number(answer.loans)" class="mt-3">They still owe {{ formatMoney(answer.loans) }} from loans. Their last pay run takes as much of it as the loan settings allow.</p>
      <p class="mt-3 text-quiet">Their wage until the last day, income tax and expenses are worked out by the pay run itself.</p>
      <details v-if="answer.source" class="mt-3"><summary class="cursor-pointer text-quiet">Rule: {{ answer.rule }}</summary><p class="mt-1 text-quiet">{{ answer.source }}</p></details>
      <div v-else class="mt-3"><p>There is no rule for this reason, so there is no leaving pay.</p><UButton v-if="company?.countryCode === 'BD' && can('payroll.settings.manage')" class="mt-2" size="sm" color="neutral" variant="outline" @click="ready">Add the rules of the Labour Act</UButton></div>
      <p v-if="answer.added" role="status" class="mt-4 rounded-lg bg-raised p-3">This is in their extra pay and deductions now. <RouterLink class="link" :to="listWith('payroll.input', [{ field: 'employeeId', operator: 'is', value: id }])">Show them</RouterLink></p>
      <UButton v-else class="mt-4" icon="i-lucide-check" :disabled="form.busy.value || !answer.lines.length" @click="add">Add to their last pay</UButton>
    </section>
  </div>
</template>

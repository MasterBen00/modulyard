<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRouter } from 'vue-router'
import { get, post, put } from '../../core/api'
import { formatMoney, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import RecordSide from '../../core/records/RecordSide.vue'
import { typesQuery, type One } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { nameFrom, short, usedNames, useRefresh, words, type Name } from './payroll'

interface Line { id?: string; title: string; code: string; kind: string; how: string; amount: string; base: string; formula: string; whole: boolean; taxable: boolean; accountId: string | null; accountIdLabel?: string; key: number; open: boolean }
interface Answer { lines: { code: string; amount: string; formula: string; uses: Record<string, string> }[]; earnings: string | null; deductions: string | null; employer: string | null; net: string | null; problems: Record<string, string>; problem: string | null }

const props = defineProps<{ id: string | null }>()
const router = useRouter()
const refresh = useRefresh()
const form = useForm()
const { data: types } = useQuery(typesQuery)
const type = computed(() => types.value?.find((t) => t.key === 'payroll.structure'))
const { data: one, error } = useQuery({ queryKey: ['record', 'payroll.structure', props.id], queryFn: () => get<One>(`/api/records/payroll.structure/${props.id}`), enabled: !!props.id, retry: false })
const { data: names } = useQuery({ queryKey: ['payroll', 'names-for-formulas'], queryFn: () => get<Name[]>('/api/payroll/names') })

let last = 0
const empty = (): Line => ({ title: '', code: '', kind: 'EARNING', how: 'FIXED', amount: '', base: 'wage', formula: '', whole: false, taxable: true, accountId: null, key: ++last, open: true })
const name = ref('')
const note = ref('')
const lines = ref<Line[]>([empty()])
const said = () => JSON.stringify([name.value, note.value, lines.value.map((l) => ({ ...l, key: 0, open: 0, accountIdLabel: 0 }))])
const saved = ref(said())
watch(one, (o) => {
  if (!o) return
  name.value = o.record.values.name as string
  note.value = (o.record.values.note as string) ?? ''
  lines.value = ((o.record.values.lines as Record<string, unknown>[]) ?? []).map((l) => ({ ...empty(), open: false, ...Object.fromEntries(Object.entries(l).map(([k, x]) => [k, x === null && k !== 'accountId' ? '' : x])) }) as Line)
  saved.value = said()
}, { immediate: true })
const editable = computed(() => (props.id ? !!type.value?.canEdit && !!one.value?.canEdit && !one.value.record.archived && !one.value.lockReason : !!type.value?.canCreate))
const dirty = computed(() => editable.value && said() !== saved.value)
const titled = (l: Line, before: string) => { if (!l.code || l.code === nameFrom(before)) l.code = nameFrom(l.title) }
function retitle(l: Line, title: string) { const before = l.title; l.title = title; titled(l, before) }
function move(i: number, by: number) { const [l] = lines.value.splice(i, 1); lines.value.splice(i + by, 0, l!) }
const plain = () => lines.value.map(({ key: _, open: __, accountIdLabel: ___, ...l }) => ({ ...l, title: l.title || null, code: l.code || null, amount: l.how === 'FORMULA' ? null : String(l.amount).replaceAll(',', '').trim() || null, base: l.how === 'PERCENT' ? l.base || null : null, formula: l.how === 'FORMULA' ? l.formula || null : null }))

async function save() {
  const worked = await form.submit(async () => {
    const values = { name: name.value || null, note: note.value || null, lines: plain() }
    if (props.id) await put(`/api/records/payroll.structure/${props.id}`, { version: one.value!.record.version, values })
    else {
      const made = await post<{ id: string }>('/api/records/payroll.structure', values)
      saved.value = said()
      await router.replace(`/r/payroll.structure/${made.id}`)
    }
    await refresh()
  })
  if (worked) toast('Saved')
  else lines.value.forEach((l, i) => { if (Object.keys(form.fields.value).some((f) => f.startsWith(`lines.${i}.`))) l.open = true })
}
async function copy() { if (await attempt(() => post(`/api/records/payroll.structure/${props.id}/actions/copy`), 'Copied. The copy is in this list.')) { await refresh(); await router.push('/r/payroll.structure') } }

// ---- the example: what these lines come to for figures you type. It uses nobody's real pay.
const example = ref<Record<string, string>>({ wage: '30000', days: '30', period_days: '30', monthly: '1' })
const usual: Record<string, string> = { planned_days: '22', worked_days: '22', worked_hours: '176', service_months: '24' }
const own = computed(() => new Set(lines.value.map((l) => l.code)))
const asked = computed(() => {
  const used = new Set(lines.value.flatMap((l) => (l.how === 'FORMULA' ? usedNames(l.formula) : l.how === 'PERCENT' ? [l.base] : ['days', 'period_days'])))
  return (names.value ?? []).filter((n) => n.what !== 'RATE' && used.has(n.name) && !own.value.has(n.name))
})
const kindsOfWage = ['monthly', 'weekly', 'daily', 'hourly']
const inputs = computed(() => asked.value.filter((n) => !kindsOfWage.includes(n.name) && n.name !== 'full_wage'))
const wageKind = computed({ get: () => kindsOfWage.find((k) => example.value[k] === '1') ?? 'monthly', set: (k) => { for (const x of kindsOfWage) example.value[x] = x === k ? '1' : '0' } })
const answer = ref<Answer>()
let timer = 0
let turn = 0
async function tryOut() {
  const mine = ++turn
  const values: Record<string, string> = {}
  for (const [n, x] of Object.entries({ ...usual, ...example.value, full_wage: example.value.full_wage || example.value.wage! })) if (/^-?\d+(\.\d+)?$/.test(String(x).replaceAll(',', '').trim())) values[n] = String(x).replaceAll(',', '').trim()
  try {
    const got = await post<Answer>('/api/payroll/try', { lines: plain(), values, on: today() })
    if (mine === turn) answer.value = got
  } catch (e) {
    if (mine === turn) answer.value = { lines: [], earnings: null, deductions: null, employer: null, net: null, problems: {}, problem: (e as Error).message }
  }
}
watch([lines, example], () => { clearTimeout(timer); timer = window.setTimeout(tryOut, 350) }, { deep: true, immediate: true })
const result = (l: Line) => answer.value?.lines.find((x) => x.code === l.code.toLowerCase())
const started = (l: Line) => !!(l.title || l.code || l.amount || l.formula)
const wrong = (i: number, field: string) => form.fields.value[`lines.${i}.${field}`] ?? (started(lines.value[i]!) ? answer.value?.problems[`${i}.${field}`] : undefined)

const bad = (i: number) => ['title', 'code', 'kind', 'how', 'amount', 'base', 'formula', 'accountId'].some((f) => wrong(i, f))
const sum = (l: Line) => (l.how === 'FORMULA' ? l.formula : l.how === 'PERCENT' ? `${l.amount || '?'}% of ${words(l.base)}` : 'Fixed amount')

const mayLeave = () => !dirty.value || window.confirm('Leave without saving your changes?')
onBeforeRouteLeave(mayLeave)
const warn = (event: BeforeUnloadEvent) => { if (dirty.value) event.preventDefault() }
onMounted(() => addEventListener('beforeunload', warn))
onBeforeUnmount(() => { removeEventListener('beforeunload', warn); clearTimeout(timer) })
</script>

<template>
  <p v-if="error" role="alert" class="panel p-5">{{ error.message }} <RouterLink to="/r/payroll.structure" class="link">Back to pay structures</RouterLink></p>
  <div v-else-if="!type || (id && !one)" class="space-y-6" aria-label="Loading"><USkeleton class="h-8 w-64" /><USkeleton class="h-72 rounded-xl" /></div>
  <template v-else>
    <PageHeader :title="id ? (one!.record.values.name as string) : 'New pay structure'" :back="{ to: '/r/payroll.structure', title: 'Pay structures' }">
      <UButton v-if="id && can('payroll.structure.create')" color="neutral" variant="outline" icon="i-lucide-copy" :disabled="dirty" @click="copy">Copy</UButton>
      <UButton v-if="editable" :loading="form.busy.value" :disabled="!!id && !dirty" @click="save">Save</UButton>
    </PageHeader>
    <UAlert v-if="one?.lockReason" class="mb-4" color="neutral" variant="subtle" icon="i-lucide-lock" :description="one.lockReason" />
    <p v-if="form.problem.value" role="alert" class="panel mb-4 px-4 py-3 text-sm text-bad">{{ form.problem.value }}</p>
    <div class="grid grid-cols-1 items-start gap-6 xl:grid-cols-[minmax(0,1fr)_23rem]">
      <form class="min-w-0 space-y-6" novalidate @submit.prevent="save">
        <fieldset :disabled="!editable" class="panel grid min-w-0 grid-cols-1 gap-4 p-5">
          <legend class="sr-only">Name and note</legend>
          <TextField v-model="name" label="Name" :error="form.fields.value.name" />
          <FormField v-slot="x" label="Note"><textarea :id="x.id" v-model="note" class="input min-h-16" /></FormField>
        </fieldset>
        <p v-if="form.fields.value.lines" role="alert" class="text-sm text-bad">{{ form.fields.value.lines }}</p>
        <ol class="space-y-3" aria-label="Lines">
          <li v-for="(l, i) in lines" :key="l.key">
            <div class="panel min-w-0">
              <div class="flex items-center gap-1 py-2 pr-3 pl-3 sm:gap-2">
                <button type="button" class="flex min-w-0 flex-1 items-center gap-2 rounded-lg px-2 py-1 text-left text-sm" :aria-expanded="l.open" @click="l.open = !l.open">
                  <UIcon name="i-lucide-chevron-right" class="size-4 shrink-0 text-quiet transition-transform" :class="l.open && 'rotate-90'" />
                  <span class="min-w-0"><span class="block truncate font-semibold">{{ l.title || `Line ${i + 1}` }}</span><span v-if="!l.open" class="block truncate" :class="bad(i) ? 'text-bad' : 'text-quiet'">{{ bad(i) ? 'Something is not right here' : sum(l) }}</span></span>
                </button>
                <span v-if="result(l)" class="text-sm tabular-nums" :class="l.kind === 'STEP' && 'text-quiet'">{{ l.kind === 'DEDUCTION' && Number(result(l)!.amount) > 0 ? '−' : '' }}{{ l.kind === 'STEP' ? short(result(l)!.amount) : formatMoney(result(l)!.amount) }}</span>
                <template v-if="editable">
                  <UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-arrow-up" :disabled="!i" :aria-label="`Move ${l.title || 'this line'} up`" @click="move(i, -1)" /><UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-arrow-down" :disabled="i === lines.length - 1" :aria-label="`Move ${l.title || 'this line'} down`" @click="move(i, 1)" />
                  <UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-trash-2" :aria-label="`Remove ${l.title || 'this line'}`" @click="lines.splice(i, 1)" />
                </template>
              </div>
              <fieldset v-if="l.open" :disabled="!editable" class="grid min-w-0 grid-cols-1 gap-4 border-t border-line p-5 sm:grid-cols-2">
                <legend class="sr-only">Line {{ i + 1 }}: {{ l.title || 'new' }}</legend>
                <TextField :model-value="l.title" label="On the payslip" :error="wrong(i, 'title')" @update:model-value="retitle(l, $event)" />
                <TextField v-model="l.code" label="Name in formulas" autocapitalize="off" spellcheck="false" :error="wrong(i, 'code')" />
                <FormField v-slot="x" label="Kind" :error="wrong(i, 'kind')"><select :id="x.id" v-model="l.kind" class="input"><option value="EARNING">Earning</option><option value="DEDUCTION">Deduction</option><option value="EMPLOYER">Employer cost</option><option value="STEP">Only for other lines</option></select></FormField>
                <FormField v-slot="x" label="How" :error="wrong(i, 'how')"><select :id="x.id" v-model="l.how" class="input"><option value="FIXED">Fixed amount</option><option value="PERCENT">Percent of something</option><option value="FORMULA">Formula</option></select></FormField>
                <TextField v-if="l.how !== 'FORMULA'" v-model="l.amount" :label="l.how === 'PERCENT' ? 'Percent' : 'Amount'" inputmode="decimal" :error="wrong(i, 'amount')" />
                <FormField v-if="l.how === 'PERCENT'" v-slot="x" label="Of" :error="wrong(i, 'base')"><input :id="x.id" v-model="l.base" class="input" list="payroll-names" autocapitalize="off" spellcheck="false" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
                <FormField v-if="l.how === 'FORMULA'" v-slot="x" class="sm:col-span-2" label="Formula" :error="wrong(i, 'formula')"><textarea :id="x.id" v-model="l.formula" class="input min-h-16 font-mono text-[13px]" autocapitalize="off" spellcheck="false" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
                <FormField v-if="l.kind !== 'STEP'" v-slot="x" :label="l.kind === 'DEDUCTION' ? 'Owed to (account)' : l.kind === 'EMPLOYER' ? 'Owed to (account)' : 'Cost account'" :error="wrong(i, 'accountId')" :help="l.kind === 'DEDUCTION' ? 'Empty: the company simply pays less, such as for absence.' : 'Empty: the usual account.'"><LinkInput :id="x.id" v-model="l.accountId" link-to="accounting.account" :label="l.accountIdLabel" :disabled="!editable" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
                <div class="space-y-2.5 self-center text-sm font-medium">
                  <label v-if="l.kind === 'EARNING' || l.kind === 'DEDUCTION'" class="flex items-center gap-2.5"><input v-model="l.taxable" type="checkbox" />{{ l.kind === 'EARNING' ? 'Counts for income tax' : 'Lowers the pay that is taxed' }}</label>
                  <label v-if="l.how === 'FIXED'" class="flex items-center gap-2.5"><input v-model="l.whole" type="checkbox" />Whole amount in a part month too</label>
                </div>
              </fieldset>
            </div>
          </li>
        </ol>
        <datalist id="payroll-names"><option v-for="l in lines.filter((x) => x.code)" :key="l.key" :value="l.code">{{ l.title }}</option><option v-for="n in names" :key="n.name" :value="n.name">{{ n.about }}</option></datalist>
        <UButton v-if="editable" color="neutral" variant="outline" icon="i-lucide-plus" @click="lines.push(empty())">Add a line</UButton>
      </form>
      <div class="min-w-0 space-y-6">
        <section class="panel p-5 text-sm" aria-label="Example">
          <h2 class="font-semibold">Try it</h2>
          <p class="mt-1 text-quiet">Type any figures. The amounts beside the lines change with them.</p>
          <div class="mt-4 grid grid-cols-2 gap-3">
            <TextField :model-value="example.wage ?? ''" @update:model-value="example.wage = $event" label="Pay for the period" inputmode="decimal" />
            <FormField v-slot="x" label="Wage for"><select :id="x.id" v-model="wageKind" class="input"><option value="monthly">A month</option><option value="weekly">A week</option><option value="daily">A day</option><option value="hourly">An hour</option></select></FormField>
            <TextField v-if="wageKind !== 'monthly' && wageKind !== 'weekly'" :model-value="example.full_wage ?? ''" :label="wageKind === 'daily' ? 'Wage of a day' : 'Wage of an hour'" inputmode="decimal" @update:model-value="example.full_wage = $event" />
            <TextField v-for="n in inputs.filter((n) => n.name !== 'wage')" :key="n.name" :model-value="example[n.name] ?? usual[n.name] ?? '0'" :label="words(n.name).replace(/^./, (c) => c.toUpperCase())" :title="n.about" inputmode="decimal" @update:model-value="example[n.name] = $event" />
          </div>
          <p v-if="answer?.problem" role="alert" class="mt-4 break-words text-bad">{{ answer.problem }}</p>
          <p v-else-if="answer && Object.keys(answer.problems).length" class="mt-4 text-quiet">The example appears when every line is complete.</p>
          <dl v-else-if="answer" class="mt-4 space-y-2 border-t border-line pt-4 [&>div]:flex [&>div]:justify-between [&>div]:gap-3 [&_dd]:tabular-nums" aria-live="polite">
            <div><dt>Earnings</dt><dd>{{ formatMoney(answer.earnings) }}</dd></div><div><dt>Deductions</dt><dd>{{ formatMoney(answer.deductions) }}</dd></div>
            <div class="font-semibold"><dt>Before tax and loans</dt><dd>{{ formatMoney(answer.net) }}</dd></div><div v-if="Number(answer.employer)" class="text-quiet"><dt>Employer costs</dt><dd>{{ formatMoney(answer.employer) }}</dd></div>
          </dl>
        </section>
        <section class="panel p-5 text-sm" aria-label="What formulas can use">
          <h2 class="font-semibold">What formulas can use</h2>
          <p class="mt-1 text-quiet">Numbers, + − * / and brackets, comparisons such as &gt;=, and, or, not, and:</p>
          <ul class="mt-2 space-y-1 text-[13px]"><li><code>min(a, b)</code>, <code>max(a, b)</code></li><li><code>round(a, 2)</code></li><li><code>if(question, when yes, when no)</code></li></ul>
          <details v-for="[title, what] in [['Contract and attendance', 'GIVEN'], ['Your rates', 'RATE'], ['Numbers entered for a person', 'QUANTITY']]" :key="what" class="mt-3 border-t border-line pt-3">
            <summary class="font-medium">{{ title }}</summary>
            <dl class="mt-2 space-y-2"><div v-for="n in names?.filter((n) => n.what === what)" :key="n.name"><dt><code class="text-[13px]">{{ n.name }}</code></dt><dd class="text-quiet">{{ n.about }}</dd></div></dl>
            <p v-if="!names?.some((n) => n.what === what)" class="mt-2 text-quiet">None yet. Add them under {{ what === 'RATE' ? 'Rates' : 'Kinds of extra' }}.</p>
          </details>
        </section>
        <section v-if="id && can('payroll.structure_use.view')" class="panel p-5 text-sm" aria-label="In use"><h2 class="font-semibold">Who is paid by it</h2><p class="mt-1 text-quiet">A structure pays somebody once it is put in use, from a day.</p><p class="mt-3"><RouterLink to="/r/payroll.structure_use" class="link">Structures in use</RouterLink></p></section>
        <RecordSide v-if="id" :type :id />
      </div>
    </div>
  </template>
</template>

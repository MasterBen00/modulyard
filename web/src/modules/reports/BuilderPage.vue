<script setup lang="ts">
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, put } from '../../core/api'
import FilterDialog from '../../core/records/FilterDialog.vue'
import { isNumber, linkedFields, operators, show, typesQuery, type Field } from '../../core/records/types'
import { can } from '../../core/session'
import { useForm } from '../../core/ui/form'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { webModules } from '../../core/modules'
import ReportChart from './charts/ReportChart.vue'
import PeriodPicker from './PeriodPicker.vue'
import { looks, type By, type Definition, type Measure, type OwnMade, type Saved } from './reports'
import ReportTable from './ReportTable.vue'

const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const types = useQuery(typesQuery)
const empty = (source = ''): Definition => ({ source, columns: [], by: [], across: false, measures: [], filters: [], period: null, compare: 'NONE', sort: null, look: 'TABLE', extra: [] })
const d = reactive<Definition>(empty())
const adds = ref(true)
const existing = ref<Saved | null>(null)
const loading = ref(!!route.params.id)
if (route.params.id) void get<Saved>(`/api/saved-reports/${route.params.id}`).then((s) => {
  existing.value = s
  Object.assign(d, s.definition, { extra: s.definition.extra ?? [] })
  adds.value = s.definition.measures.length > 0
}).finally(() => (loading.value = false))

const type = computed(() => types.data.value?.find((t) => t.key === d.source))
const sources = computed(() => [...webModules, { key: 'own', title: 'Your own records' }].map((m) => ({ title: m.title, types: (types.data.value ?? []).filter((t) => t.key.startsWith(`${m.key}.`)) })).filter((g) => g.types.length))
/** Fields of the record, and those of its lines written as "lines.itemId". */
const all = computed(() => (type.value?.fields ?? []).flatMap((f): (Field & { of?: string })[] => (f.kind === 'LINES' ? f.lines.map((l) => ({ ...l, name: `${f.name}.${l.name}`, title: `${l.title} (${f.title.toLowerCase()})`, of: f.name })) : [f])))
const plain = computed(() => all.value.filter((f) => !f.of))
/** What can be used of the records that a field links to, such as the town of the customer. */
const joined = computed(() => all.value.filter((f) => f.kind === 'LINK').map((link) => ({ title: link.title, of: link.of, fields: linkedFields(types.data.value ?? [], link).map((f) => ({ ...f, of: link.of })) })).filter((g) => g.fields.length))
const known = computed(() => [...all.value, ...joined.value.flatMap((g) => g.fields)])
const GROUPS = ['CHOICE', 'LINK', 'YES_NO', 'DATE', 'MOMENT', 'TEXT']
const groupable = computed(() => all.value.filter((f) => GROUPS.includes(f.kind)))
const dates = computed(() => plain.value.filter((f) => f.kind === 'DATE' || f.kind === 'MOMENT'))
const lines = computed(() => [...d.by.map((b) => b.field), ...d.measures.map((m) => m.field ?? '')].map((f) => (f.startsWith('custom.') ? null : /^([^.>]+)\./.exec(f)?.[1])).find((f) => f))
/** An amount of the whole record cannot be split over its lines. */
const amounts = computed(() => all.value.filter((f) => isNumber(f) && (lines.value ? f.of === lines.value : true)))
const isDate = (name: string) => ['DATE', 'MOMENT'].includes(known.value.find((f) => f.name === name)?.kind ?? '')

function choose(source: string) {
  Object.assign(d, empty(source))
  const date = dates.value.find((f) => f.name === 'date') ?? dates.value[0]
  if (date) d.period = { field: date.name, preset: 'THIS_YEAR', from: null, to: null }
  d.columns = plain.value.filter((f) => f.inList).slice(0, 6).map((f) => f.name)
  const money = plain.value.find((f) => f.name === 'total') ?? plain.value.find((f) => f.kind === 'MONEY')
  if (adds.value) d.measures = [money ? { how: 'SUM', field: money.name } : { how: 'COUNT', field: null }]
}
/** The letters that stand for the columns with numbers. */
const letters = computed(() => (adds.value ? d.measures.map((m) => (m.how === 'COUNT' ? `number of ${type.value?.pluralTitle.toLowerCase()}` : `${hows.find(([h]) => h === m.how)?.[1].toLowerCase()} ${known.value.find((f) => f.name === m.field)?.title.toLowerCase() ?? ''}`)) : d.columns.map((c) => known.value.find((f) => f.name === c)).filter((f) => f && isNumber(f)).map((f) => f!.title.toLowerCase())).map((title, i) => ({ letter: 'abcdefghijklmnopqrstuvwxyz'[i], title })))
const extra = computed(() => d.extra!)
watch(adds, (now) => { if (now && !d.measures.length) d.measures = [{ how: 'COUNT', field: null }]; d.extra = []; if (!now) { d.look = 'TABLE'; d.measures = []; d.by = []; d.across = false; d.sort = null } })
function setBy(i: number, field: string) {
  d.by[i] = { field, step: isDate(field) ? 'MONTH' : null }
  if (!lines.value) return
  // Amounts of the whole record make way for the same kind of amount on the lines.
  const own = amounts.value.find((a) => a.kind === 'MONEY' && a.name.endsWith('.amount')) ?? amounts.value.find((a) => a.kind === 'MONEY') ?? amounts.value[0]
  d.measures = d.measures.map((m) => (m.how === 'COUNT' || m.field?.startsWith(`${lines.value}.`) ? m : own ? { how: m.how, field: own.name } : { how: 'COUNT', field: null }))
}
const measureKey = (m: Measure) => (m.how === 'COUNT' ? 'COUNT' : `${m.how} ${m.field}`)
const setMeasure = (i: number, key: string) => { const [how, field] = key.split(' '); d.measures[i] = { how: how as Measure['how'], field: field ?? null } }
const hows: [Measure['how'], string][] = [['SUM', 'Total of'], ['AVERAGE', 'Average of'], ['HIGHEST', 'Highest'], ['LOWEST', 'Lowest']]
const steps: [NonNullable<By['step']>, string][] = [['DAY', 'Each day'], ['WEEK', 'Each week'], ['MONTH', 'Each month'], ['QUARTER', 'Each quarter'], ['YEAR', 'Each year']]
const describe = (f: Definition['filters'][number]) => { const field = known.value.find((x) => x.name === f.field); return field ? `${field.title} ${operators(field).find((o) => o.value === f.operator)?.title ?? f.operator}${['empty', 'filled'].includes(f.operator) ? '' : ` ${show(field, f.value, f.label)}`}` : f.field }
const filtering = ref(false)

const definition = computed(() => JSON.stringify({ ...d, extra: d.extra!.filter((e) => e.title.trim() && e.formula.trim()), by: d.by.filter((b) => b.field), across: d.across && d.by.length > 1 }))
const ready = computed(() => !!type.value && !loading.value && (adds.value ? d.measures.length > 0 : d.columns.length > 0) && (d.period?.preset !== 'CUSTOM' || (!!d.period.from && !!d.period.to)))
const made = useQuery({ queryKey: computed(() => ['list', 'try', definition.value]), queryFn: () => post<OwnMade>('/api/saved-reports/try', JSON.parse(definition.value)), enabled: ready, placeholderData: keepPreviousData, retry: false })

const saving = ref(false)
const form = reactive({ name: '', about: '', shared: false })
const { busy, problem, fields, submit } = useForm()
const ask = () => { Object.assign(form, { name: existing.value ? (existing.value.mine ? existing.value.name : `${existing.value.name} (mine)`) : '', about: existing.value?.about ?? '', shared: existing.value?.mine ? existing.value.shared : false }); saving.value = true }
const save = () => submit(async () => {
  const body = { ...form, definition: JSON.parse(definition.value), version: existing.value?.version ?? 0 }
  const saved = existing.value?.mine ? await put<Saved>(`/api/saved-reports/${existing.value.id}`, body) : await post<Saved>('/api/saved-reports', body)
  await client.invalidateQueries({ queryKey: ['saved-reports'] })
  await router.push(`/reports/own/${saved.id}`)
})
</script>

<template>
  <PageHeader :title="existing?.mine ? `Change ${existing.name}` : 'Build a report'" :back="{ to: '/reports', title: 'Reports' }"><UButton icon="i-lucide-check" :disabled="!ready || !!made.error.value" @click="ask">Save report</UButton></PageHeader>
  <div class="grid items-start gap-6 lg:grid-cols-[20rem_minmax(0,1fr)]">
    <form class="panel space-y-5 p-4" @submit.prevent>
      <FormField v-slot="f" label="What is it about?"><select :id="f.id" class="input" :value="d.source" @change="choose(($event.target as HTMLSelectElement).value)"><option value="" disabled>Choose…</option><optgroup v-for="g in sources" :key="g.title" :label="g.title"><option v-for="t in g.types" :key="t.key" :value="t.key">{{ t.pluralTitle }}</option></optgroup></select></FormField>
      <template v-if="type">
        <fieldset class="grid grid-cols-2 gap-1 rounded-lg bg-raised p-1 text-sm"><legend class="sr-only">Kind of report</legend>
          <label v-for="[value, title] in [[true, 'Add up'], [false, 'List']] as const" :key="title" class="cursor-pointer rounded-md py-1.5 text-center has-checked:bg-panel has-checked:font-medium has-checked:shadow-sm has-focus-visible:outline-2 has-focus-visible:outline-brand"><input v-model="adds" type="radio" class="sr-only" :value="value" />{{ title }}</label>
        </fieldset>
        <template v-if="adds">
          <fieldset class="space-y-2"><legend class="mb-1.5 text-sm font-medium">Show</legend>
            <div v-for="(m, i) in d.measures" :key="i" class="flex gap-1">
              <select class="input" :aria-label="`Amount ${i + 1}`" :value="measureKey(m)" @change="setMeasure(i, ($event.target as HTMLSelectElement).value)"><option value="COUNT">Number of {{ type.pluralTitle.toLowerCase() }}</option><optgroup v-for="[how, title] in hows" :key="how" :label="title"><option v-for="a in amounts" :key="a.name" :value="`${how} ${a.name}`">{{ title }} {{ a.title.toLowerCase() }}</option></optgroup></select>
              <UButton v-if="d.measures.length > 1" color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Remove amount ${i + 1}`" @click="d.measures.splice(i, 1)" />
            </div>
            <UButton v-if="d.measures.length < 6" size="sm" color="neutral" variant="ghost" icon="i-lucide-plus" @click="d.measures.push({ how: 'COUNT', field: null })">Another amount</UButton>
          </fieldset>
          <fieldset class="space-y-2"><legend class="mb-1.5 text-sm font-medium">For each</legend>
            <div v-for="(b, i) in d.by" :key="i" class="flex gap-1">
              <select class="input" :aria-label="`Group ${i + 1}`" :value="b.field" @change="setBy(i, ($event.target as HTMLSelectElement).value)"><option value="" disabled>Choose…</option><option v-for="g in groupable" :key="g.name" :value="g.name">{{ g.title }}</option><optgroup v-for="g in joined" :key="`${g.of} ${g.title}`" :label="g.of ? `${g.title}, for each line` : g.title"><option v-for="x in g.fields.filter((x) => GROUPS.includes(x.kind))" :key="x.name" :value="x.name">{{ x.title }}</option></optgroup></select>
              <select v-if="isDate(b.field)" v-model="b.step" class="input w-auto" :aria-label="`Step of group ${i + 1}`"><option v-for="[key, title] in steps" :key="key" :value="key">{{ title }}</option></select>
              <UButton color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Remove group ${i + 1}`" @click="d.by.splice(i, 1)" />
            </div>
            <UButton v-if="d.by.length < 3" size="sm" color="neutral" variant="ghost" icon="i-lucide-plus" @click="d.by.push({ field: '', step: null })">{{ d.by.length ? 'Another group' : 'Add a group' }}</UButton>
            <label v-if="d.by.filter((b) => b.field).length > 1" class="flex items-center gap-2 text-sm"><input v-model="d.across" type="checkbox" />Show the last group as columns</label>
          </fieldset>
        </template>
        <fieldset v-else><legend class="mb-1.5 text-sm font-medium">Columns</legend><div class="max-h-64 space-y-1 overflow-y-auto"><label v-for="f in plain" :key="f.name" class="flex items-center gap-2 py-0.5 text-sm"><input v-model="d.columns" type="checkbox" :value="f.name" />{{ f.title }}</label>
          <details v-for="g in joined.filter((g) => !g.of)" :key="g.title"><summary class="cursor-pointer py-0.5 text-sm text-brand">From {{ g.title.toLowerCase() }}</summary><label v-for="x in g.fields" :key="x.name" class="flex items-center gap-2 py-0.5 pl-4 text-sm"><input v-model="d.columns" type="checkbox" :value="x.name" />{{ x.title }}</label></details></div></fieldset>
        <fieldset v-if="!(d.across && d.by.length > 1)" class="space-y-2"><legend class="mb-1.5 text-sm font-medium">Worked out columns</legend>
          <p v-if="extra.length" class="text-sm text-quiet"><template v-if="letters.length">Such as a * 100 / b. <span v-for="l in letters" :key="l.letter" class="block"><b>{{ l.letter }}</b> is the {{ l.title }}</span></template><template v-else>Choose a column with numbers first.</template></p>
          <div v-for="(e, i) in extra" :key="i" class="space-y-1 rounded-lg border border-line p-2">
            <div class="flex gap-1"><input v-model.lazy="e.title" class="input" maxlength="80" placeholder="Name" :aria-label="`Name of worked out column ${i + 1}`" /><UButton color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Remove worked out column ${i + 1}`" @click="extra.splice(i, 1)" /></div>
            <div class="flex gap-1"><input v-model.lazy="e.formula" class="input" maxlength="1000" placeholder="a / b" :aria-label="`Formula of worked out column ${i + 1}`" /><select v-model="e.kind" class="input w-auto" :aria-label="`Kind of worked out column ${i + 1}`"><option value="NUMBER">Number</option><option value="MONEY">Money</option><option value="PERCENT">Percent</option></select></div>
          </div>
          <UButton v-if="extra.length < 6" size="sm" color="neutral" variant="ghost" icon="i-lucide-plus" @click="extra.push({ title: '', formula: '', kind: 'NUMBER' })">Work out a column</UButton>
        </fieldset>
        <FormField v-if="dates.length" v-slot="f" label="Days">
          <div class="space-y-2">
            <select :id="f.id" class="input" :value="d.period?.field ?? ''" @change="d.period = ($event.target as HTMLSelectElement).value ? { field: ($event.target as HTMLSelectElement).value, preset: d.period?.preset ?? 'THIS_YEAR', from: d.period?.from ?? null, to: d.period?.to ?? null } : null"><option value="">All days</option><option v-for="x in dates" :key="x.name" :value="x.name">By {{ x.title.toLowerCase() }}</option></select>
            <PeriodPicker v-if="d.period" :model-value="d.period" @update:model-value="d.period = { ...d.period!, ...$event }" />
          </div>
        </FormField>
        <FormField v-if="adds && d.period && !(d.across && d.by.length > 1)" v-slot="f" label="Compare with"><select :id="f.id" v-model="d.compare" class="input"><option value="NONE">Nothing</option><option value="BEFORE">The time before</option><option value="YEAR">The same days a year before</option></select></FormField>
        <div><p class="mb-1.5 text-sm font-medium">Only when</p>
          <ul v-if="d.filters.length" class="mb-2 space-y-1 text-sm"><li v-for="(x, i) in d.filters" :key="i" class="flex items-center justify-between gap-1 rounded-lg border border-line py-0.5 pr-0.5 pl-3">{{ describe(x) }}<UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Remove filter: ${describe(x)}`" @click="d.filters.splice(i, 1)" /></li></ul>
          <UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-plus" @click="filtering = true">Add a filter</UButton>
        </div>
        <FormField v-slot="f" label="Order">
          <select v-if="adds" :id="f.id" class="input" :value="d.sort ?? ''" @change="d.sort = ($event.target as HTMLSelectElement).value || null"><option value="">By group</option><option v-for="(m, i) in d.measures" :key="i" :value="String(i)">Highest {{ made.data.value?.result.columns.length && m.how === 'COUNT' ? 'number' : all.find((x) => x.name === m.field)?.title.toLowerCase() ?? 'number' }} first</option></select>
          <select v-else :id="f.id" class="input" :value="d.sort ?? ''" @change="d.sort = ($event.target as HTMLSelectElement).value || null"><option value="">As in the list</option><template v-for="x in plain.filter((p) => d.columns.includes(p.name))" :key="x.name"><option :value="x.name">{{ x.title }}</option><option :value="`-${x.name}`">{{ x.title }}, highest or newest first</option></template></select>
        </FormField>
        <FormField v-if="adds && d.by.length" v-slot="f" label="Also show"><select :id="f.id" v-model="d.look" class="input"><option v-for="[value, title] in looks" :key="value" :value>{{ title }}</option></select></FormField>
      </template>
    </form>
    <div class="min-w-0" aria-live="polite">
      <UEmpty v-if="!type" icon="i-lucide-chart-column" title="Your report appears here" description="Choose what it is about. It changes while you build." />
      <p v-else-if="made.error.value" role="alert" class="panel p-5 text-sm">{{ made.error.value.message }}</p>
      <USkeleton v-else-if="!made.data.value" class="h-72 w-full rounded-xl" />
      <div v-else :class="made.isPlaceholderData.value && 'opacity-50'">
        <div v-if="d.look !== 'TABLE' && adds" class="panel mb-6 p-5"><ReportChart :result="made.data.value.result" :look="d.look" :most="12" /></div>
        <ReportTable :result="made.data.value.result" :made-at="made.data.value.madeAt" />
      </div>
    </div>
  </div>
  <FilterDialog v-if="filtering && type" :type @close="filtering = false" @add="d.filters.push($event); filtering = false" />
  <ModalDialog v-if="saving" title="Save report" @close="saving = false">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <FormField v-slot="f" label="Name" required :error="fields.name"><input :id="f.id" v-model="form.name" class="input" maxlength="120" :aria-invalid="f.invalid" :aria-describedby="f.describedby" /></FormField>
      <FormField v-slot="f" label="What is it for?" :error="fields.about"><input :id="f.id" v-model="form.about" class="input" maxlength="500" /></FormField>
      <label v-if="can('reports.share')" class="flex items-start gap-2 text-sm"><input v-model="form.shared" type="checkbox" class="mt-0.5" /><span>Share it<span class="block text-quiet">Each person sees only the records their role allows.</span></span></label>
      <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
      <UButton type="submit" :loading="busy">Save report</UButton>
    </form>
  </ModalDialog>
</template>

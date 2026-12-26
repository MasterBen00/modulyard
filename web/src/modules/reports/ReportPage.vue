<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get } from '../../core/api'
import { typesQuery, type Field, type One } from '../../core/records/types'
import ValueInput from '../../core/records/ValueInput.vue'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { Problem } from '../../core/api'
import ReportChart from './charts/ReportChart.vue'
import { looks, reportsQuery, type Look, type Made } from './reports'
import ReportTable from './ReportTable.vue'
import { company, me } from '../../core/session'

// The questions live in the address, so a report can be shared, printed and opened again.
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const reports = useQuery(reportsQuery)
const key = computed(() => route.params.key as string)
const report = computed(() => reports.data.value?.find((r) => r.key === key.value))
const asked = computed(() => new URLSearchParams(Object.entries(route.query).filter((q): q is [string, string] => typeof q[1] === 'string' && q[1] !== '')).toString())
const ready = computed(() => !!report.value && report.value.questions.every((q) => !q.required || route.query[q.name]))
const made = useQuery({ queryKey: computed(() => ['list', 'report', key.value, asked.value]), queryFn: () => get<Made>(`/api/reports/${key.value}?${asked.value}`), enabled: ready, retry: false })

const answers = ref<Record<string, unknown>>({})
const labels = ref<Record<string, string>>({})
watch([report, () => made.data.value?.answers, () => route.query], async () => {
  if (!report.value) return
  answers.value = { ...Object.fromEntries(report.value.questions.map((q) => [q.name, route.query[q.name] || null])), ...made.data.value?.answers }
  for (const q of report.value.questions) {
    const id = answers.value[q.name]
    if (q.kind !== 'LINK' || !id || labels.value[q.name]) continue
    const types = await client.ensureQueryData(typesQuery)
    const one = await get<One>(`/api/records/${q.linkTo}/${id}`).catch(() => null)
    if (one) labels.value[q.name] = String(one.record.values[types.find((t) => t.key === q.linkTo)!.nameField])
  }
}, { immediate: true })
watch(key, () => { labels.value = {} })
// Some reports are best read as a picture.
const look = ref<Look>('TABLE')
watch(key, (k) => { look.value = (({ 'accounting.coming_back': 'SHADES', 'accounting.by_country': 'MAP' }) as Record<string, Look>)[k] ?? 'TABLE' }, { immediate: true })
function picked(q: Field, option: { label: string } | null) { labels.value[q.name] = option?.label ?? '' }
const change = () => router.push({ query: Object.fromEntries(Object.entries(answers.value).filter(([, v]) => v !== null && v !== '' && v !== false).map(([k, v]) => [k, String(v)]).concat(['companies', 'column', 'rates'].filter((k) => route.query[k]).map((k) => [k, String(route.query[k])]))) })

// Several companies side by side. It is part of the address too, so files, prints and emails show the same.
const several = ref(false)
const with_ = ref<string[]>([])
const rates = ref<Record<string, string>>({})
const column = ref('')
const numbers = ref<string[]>([])
watch(() => made.data.value, (m) => { if (m && !route.query.companies) numbers.value = [...new Set(m.result.columns.filter((c) => ['MONEY', 'DECIMAL', 'WHOLE_NUMBER'].includes(c.kind)).map((c) => c.title))] })
watch(() => route.query, (q) => {
  with_.value = q.companies ? String(q.companies).split(',') : me.value?.companyId ? [me.value.companyId] : []
  rates.value = Object.fromEntries(String(q.rates ?? '').split(',').filter(Boolean).map((r) => r.split(':') as [string, string]))
  column.value = String(q.column ?? '')
  several.value ||= !!q.companies
}, { immediate: true })
const compare = () => router.push({ query: { ...route.query, companies: with_.value.join(','), column: column.value || undefined, rates: with_.value.filter((id) => rates.value[id]).map((id) => `${id}:${rates.value[id]}`).join(',') || undefined } })
function alone() {
  several.value = false
  return router.push({ query: { ...route.query, companies: undefined, column: undefined, rates: undefined } })
}
const problems = computed(() => (made.error.value instanceof Problem ? made.error.value.fields : {}))
const file = (kind: string) => `/api/reports/${key.value}/${kind}${kind.includes('?') ? '&' : '?'}${asked.value}`
</script>

<template>
  <PageHeader :title="report?.title ?? 'Report'" :note="report?.about" :back="{ to: '/reports', title: 'Reports' }">
    <UButton v-if="!several && report && (me?.companies.length ?? 0) > 1" color="neutral" variant="ghost" icon="i-lucide-building-2" @click="several = true">Several companies</UButton>
    <template v-if="made.data.value">
      <UButton color="neutral" variant="ghost" icon="i-lucide-mail" :to="{ path: '/report-emails', query: { report: key, ...route.query } }">Send by email</UButton>
      <UButton color="neutral" variant="outline" icon="i-lucide-file-spreadsheet" external :to="file('file?format=xlsx')">Excel</UButton>
      <UButton color="neutral" variant="outline" icon="i-lucide-printer" external :to="file('print')" target="_blank">PDF</UButton>
    </template>
  </PageHeader>
  <p v-if="reports.data.value && !report" role="alert" class="panel p-5">This report does not exist, or your role does not include it.</p>
  <template v-else-if="report">
    <form v-if="report.questions.length" class="panel mb-6 grid items-start gap-4 p-4 sm:grid-cols-2 lg:flex lg:flex-wrap" novalidate @submit.prevent="change">
      <FormField v-for="q in report.questions" :key="q.name" v-slot="x" class="lg:w-52" :label="q.title" :required="q.required" :error="problems[q.name]">
        <ValueInput :id="x.id" v-model="answers[q.name]" :field="q" :label="labels[q.name]" :invalid="x.invalid" :describedby="x.describedby" @picked="picked(q, $event)" />
      </FormField>
      <UButton type="submit" class="lg:mt-6.5" icon="i-lucide-play" :loading="made.isFetching.value">Show</UButton>
    </form>
    <section v-if="several && me" class="panel mb-6 space-y-4 p-4" aria-label="Several companies">
      <fieldset><legend class="mb-2 text-sm font-medium">Put side by side</legend>
        <ul class="space-y-2 text-sm">
          <li v-for="c in me.companies" :key="c.id" class="flex flex-wrap items-center gap-x-4 gap-y-2">
            <label class="flex min-h-9 min-w-48 items-center gap-2.5"><input v-model="with_" type="checkbox" :value="c.id" />{{ c.name }}</label>
            <label v-if="with_.includes(c.id) && c.id !== me.companyId" class="flex items-center gap-2 text-quiet">1 of its money is <input v-model="rates[c.id]" class="input w-28 text-right" inputmode="decimal" :aria-label="`Rate of ${c.name}`" /> {{ company?.currencyCode }}</label>
          </li>
        </ul>
        <p class="mt-2 text-sm text-quiet">A rate is only needed for a company that keeps its books in another currency.</p>
      </fieldset>
      <FormField v-if="numbers.length > 1" v-slot="x" label="What to compare" class="max-w-xs"><select :id="x.id" v-model="column" class="input"><option value="">The last amount</option><option v-for="n in numbers" :key="n">{{ n }}</option></select></FormField>
      <p v-if="made.error.value && (problems.rates || problems.column || problems.companies)" role="alert" class="text-sm text-bad">{{ problems.rates ?? problems.column ?? problems.companies }}</p>
      <div class="flex gap-2"><UButton :disabled="with_.length < 2" @click="compare">Compare</UButton><UButton color="neutral" variant="outline" @click="alone">Only this company</UButton></div>
    </section>
    <p v-if="made.error.value && !Object.keys(problems).length" role="alert" class="panel p-5 text-sm">{{ made.error.value.message }}</p>
    <p v-else-if="!ready" class="panel p-5 text-sm text-quiet">Answer the questions above first.</p>
    <USkeleton v-else-if="!made.data.value" class="h-72 w-full rounded-xl" />
    <template v-else>
      <div v-if="!made.data.value.result.problem" class="mb-4 flex items-center gap-2 text-sm"><label for="look" class="text-quiet">Also show</label><select id="look" v-model="look" class="input w-auto"><option v-for="[value, title] in looks" :key="value" :value>{{ title }}</option></select></div>
      <div v-if="look !== 'TABLE' && !made.data.value.result.problem" class="panel mb-6 p-5" :class="['BAR', 'FUNNEL'].includes(look) && 'max-w-3xl'"><ReportChart :result="made.data.value.result" :look :most="12" /></div>
      <ReportTable :result="made.data.value.result" :cut="made.data.value.cut" :made-at="made.data.value.madeAt" />
    </template>
  </template>
</template>

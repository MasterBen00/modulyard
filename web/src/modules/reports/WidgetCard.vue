<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatMoment, formatNumber } from '../../core/format'
import ReportChart from './charts/ReportChart.vue'
import TrendChart from './charts/TrendChart.vue'
import type { Days } from './PeriodPicker.vue'
import ReportTable from './ReportTable.vue'
import { change, figuresQuery, isGood, presetTitle, reportsQuery, savedQuery, showFigure, type FigureValue, type Made, type OwnMade, type Trend, type Widget } from './reports'

const props = defineProps<{ widget: Widget; days: Days; twin?: number }>()
const figures = useQuery(figuresQuery)
const figure = computed(() => figures.data.value?.find((f) => f.key === props.widget.figure))
const isReport = computed(() => props.widget.kind === 'REPORT')
const own = computed(() => isReport.value && !props.widget.report!.includes('.'))
const asked = computed(() => new URLSearchParams(Object.entries({ preset: props.days.preset, from: props.days.from, to: props.days.to }).filter((p): p is [string, string] => !!p[1])).toString())
const ready = computed(() => props.days.preset !== 'CUSTOM' || (!!props.days.from && !!props.days.to))
const value = useQuery({ queryKey: computed(() => ['list', 'figure', props.widget.figure, asked.value]), queryFn: () => get<FigureValue>(`/api/figures/${props.widget.figure}/value?${asked.value}`), enabled: computed(() => !!figure.value && ready.value), placeholderData: keepPreviousData, retry: false })
const trend = useQuery({ queryKey: computed(() => ['list', 'trend', props.widget.figure, asked.value]), queryFn: () => get<Trend>(`/api/figures/${props.widget.figure}/trend?${asked.value}`), enabled: computed(() => !!figure.value && ready.value && props.widget.kind === 'TREND'), placeholderData: keepPreviousData, retry: false })
// A module's report asks for days itself. It gets the same days as the figures beside it, so the numbers agree.
const days = useQuery({ queryKey: computed(() => ['list', 'days', asked.value]), queryFn: async () => { const f = figures.data.value![0]!; const v = await get<FigureValue>(`/api/figures/${f.key}/value?${asked.value}`); return { from: v.from, to: v.to } }, enabled: computed(() => isReport.value && !own.value && ready.value && !!figures.data.value?.length), staleTime: 60_000, placeholderData: keepPreviousData })
const questions = computed(() => new URLSearchParams({ ...props.widget.answers, from: days.data.value?.from ?? '', to: days.data.value?.to ?? '', on: days.data.value?.to ?? '' }).toString())
const report = useQuery({
  queryKey: computed(() => ['list', 'widget', props.widget.report, own.value ? asked.value : questions.value]),
  queryFn: () => get<Made | OwnMade>(own.value ? `/api/saved-reports/${props.widget.report}/made?${asked.value}` : `/api/reports/${props.widget.report}?${questions.value}`),
  enabled: computed(() => isReport.value && ready.value && (own.value || !!days.data.value)), placeholderData: keepPreviousData, retry: false,
})
const reports = useQuery({ ...reportsQuery, enabled: isReport })
const saved = useQuery({ ...savedQuery, enabled: isReport })
/** The same report can be there twice, added up in another way. */
const readyTitle = computed(() => {
  const view = reports.data.value?.find((r) => r.key === props.widget.report)
  const by = view?.questions.find((q) => q.name === 'by')?.choices.find((c) => c.value === props.widget.answers.by)?.title
  return view && by ? `${view.title} by ${by.toLowerCase()}` : view?.title
})
const title = computed(() => props.widget.title || figure.value?.title || (own.value ? saved.data.value?.find((r) => r.id === props.widget.report)?.name : readyTitle.value) || 'Report')
/** A screen reader lists the parts of a page by name. Those with the same title also say what they are, and which one. */
const KINDS = { NUMBER: 'number', TARGET: 'target', TREND: 'over time', REPORT: 'report' }
const name = computed(() => (props.twin === undefined ? title.value : `${title.value}, ${KINDS[props.widget.kind]}${props.twin ? ` ${props.twin + 1}` : ''}`))
const link = computed(() => (isReport.value ? (own.value ? `/reports/own/${props.widget.report}?${asked.value}` : `/reports/${props.widget.report}?${questions.value}`) : value.data.value?.link ?? null))
const error = computed(() => (isReport.value ? report : props.widget.kind === 'TREND' ? trend : value).error.value?.message ?? (figures.data.value && !isReport.value && !figure.value ? 'Your role does not include this figure.' : null))
const loading = computed(() => (isReport.value ? report : props.widget.kind === 'TREND' ? trend : value).isPlaceholderData.value)
const madeAt = computed(() => (isReport.value ? report.data.value?.madeAt : value.data.value?.madeAt))

const show = (v: number | string | null) => showFigure(figure.value!, v === null ? null : String(v))
const percent = computed(() => (value.data.value ? change(value.data.value.value, value.data.value.before) : null))
const good = computed(() => (percent.value === null ? null : isGood(figure.value!, percent.value)))
const reached = computed(() => { const v = value.data.value; return v?.target && Number(v.target) > 0 ? Math.round((Number(v.value ?? 0) / Number(v.target)) * 100) : null })
const short = new Intl.DateTimeFormat('en-GB', { month: 'short', timeZone: 'UTC' })
const month = (day: string) => short.format(new Date(day))
const points = computed(() => (trend.data.value?.points ?? []).map((p) => {
  const step = trend.data.value!.step
  return {
    label: step === 'YEAR' ? p.from.slice(0, 4) : step === 'MONTH' ? month(p.from) : `${Number(p.from.slice(8))} ${month(p.from)}`,
    long: p.from === p.to ? formatDate(p.from) : `${formatDate(p.from)} to ${formatDate(p.to)}`,
    value: p.value === null ? null : Number(p.value), before: p.before === null ? null : Number(p.before), beforeLong: 'before',
  }
}))
const table = ref(false)
</script>

<template>
  <section class="panel flex h-full min-w-0 flex-col p-4" :aria-label="name">
    <header class="mb-2 flex items-start justify-between gap-2">
      <h2 class="flex min-w-0 items-center gap-1.5 text-sm font-medium"><RouterLink v-if="link" :to="link" class="truncate hover:text-brand hover:underline">{{ title }}</RouterLink><span v-else class="truncate">{{ title }}</span>
        <UPopover v-if="figure || madeAt" :content="{ side: 'top' }"><button type="button" class="grid size-5 shrink-0 place-items-center rounded text-dimmed hover:text-ink" :aria-label="`About ${title}`"><UIcon name="i-lucide-info" class="size-3.5" /></button>
          <template #content><div class="max-w-72 space-y-1 p-3 text-sm"><p v-if="figure">{{ figure.about }}</p><p v-if="madeAt" class="text-quiet">Last updated {{ formatMoment(madeAt) }}.</p></div></template>
        </UPopover>
      </h2>
      <UButton v-if="widget.kind === 'TREND' && points.length" size="xs" color="neutral" variant="ghost" :icon="table ? 'i-lucide-chart-no-axes-column' : 'i-lucide-table'" :aria-label="table ? `Show ${title} as a chart` : `Show ${title} as a table`" @click="table = !table" />
    </header>
    <p v-if="error" role="alert" class="text-sm text-quiet">{{ error }}</p>
    <p v-else-if="!ready" class="text-sm text-quiet">Choose the first and the last day.</p>
    <div v-else class="min-h-0 flex-1 transition-opacity" :class="loading && 'opacity-50'">
      <template v-if="widget.kind === 'NUMBER' || widget.kind === 'TARGET'">
        <USkeleton v-if="!value.data.value || !figure" class="h-8 w-32" />
        <template v-else>
          <p class="text-xl font-semibold sm:text-2xl tracking-tight break-words" :class="value.data.value.value === null && 'text-base! font-normal! text-quiet'">{{ show(value.data.value.value) }}<span v-if="figure.kind === 'DECIMAL' && figure.title.endsWith('%') && value.data.value.value !== null">%</span></p>
          <template v-if="widget.kind === 'TARGET'">
            <template v-if="reached !== null">
              <div class="mt-3 h-2 rounded-full bg-brand/15" role="meter" :aria-valuenow="Math.min(100, Math.max(0, reached))" aria-valuemin="0" aria-valuemax="100" :aria-label="`${title}, part of the target`"><div class="h-2 rounded-full bg-brand" :style="{ width: `${Math.min(100, Math.max(0, reached))}%` }" /></div>
              <p class="mt-1.5 text-sm text-quiet">{{ formatNumber(reached) }}% of {{ show(value.data.value.target) }}</p>
            </template>
            <p v-else class="mt-1 text-sm text-quiet">No target for these months. <RouterLink to="/figures" class="link">Set one</RouterLink></p>
          </template>
          <p v-else-if="percent !== null" class="mt-1 flex items-center gap-1 text-sm text-quiet" :title="`${formatDate(value.data.value.beforeFrom)} to ${formatDate(value.data.value.beforeTo)}: ${show(value.data.value.before)}`">
            <span class="inline-flex items-center gap-0.5 font-medium" :class="good === null ? 'text-ink' : good ? 'text-success' : 'text-bad'"><UIcon :name="percent > 0 ? 'i-lucide-arrow-up-right' : percent < 0 ? 'i-lucide-arrow-down-right' : 'i-lucide-minus'" class="size-4" />{{ formatNumber(Math.abs(percent)) }}%<span class="sr-only">{{ percent < 0 ? 'less' : 'more' }}{{ good === null ? '' : good ? ', which is good' : ', which is not good' }}</span></span> than before
          </p>
          <p v-else class="mt-1 text-sm text-quiet">{{ value.data.value.before === null || !Number(value.data.value.before) ? 'No earlier figure' : '' }}</p>
        </template>
      </template>
      <template v-else-if="widget.kind === 'TREND'">
        <USkeleton v-if="!trend.data.value || !figure" class="h-full min-h-24" />
        <div v-else-if="table" class="h-full overflow-auto" tabindex="0"><table class="table"><thead><tr><th scope="col">Days</th><th scope="col" class="text-right">{{ presetTitle(props.days.preset) }}</th><th scope="col" class="text-right">Before</th></tr></thead><tbody><tr v-for="p in points" :key="p.long"><td class="py-1.5!">{{ p.long }}</td><td class="py-1.5! text-right tabular-nums">{{ p.value === null ? '' : show(p.value) }}</td><td class="py-1.5! text-right tabular-nums">{{ p.before === null ? '' : show(p.before) }}</td></tr></tbody></table></div>
        <TrendChart v-else :points :look="widget.look === 'BAR' ? 'BAR' : 'LINE'" :name="title" :show />
      </template>
      <template v-else>
        <USkeleton v-if="!report.data.value" class="h-full min-h-24" />
        <ReportChart v-else-if="widget.look && widget.look !== 'TABLE'" class="max-h-full overflow-auto" :result="report.data.value.result" :look="widget.look" :most="widget.look !== 'BAR' ? undefined : widget.height > 2 ? 11 : widget.height > 1 ? 6 : 2" />
        <ReportTable v-else :result="report.data.value.result" small />
      </template>
    </div>
  </section>
</template>

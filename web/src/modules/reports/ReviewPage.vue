<script setup lang="ts">
import { useQueries, useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { get, put } from '../../core/api'
import { today } from '../../core/format'
import { company } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import { figuresQuery, showFigure, type Widget } from './reports'
import WidgetCard from './WidgetCard.vue'

/** The review of a month: figures, a chart, a few words, and what probably comes next. Made to be printed or saved as a PDF. */
interface Part { figure: string; note: string | null }
interface Review { month: string; saved: boolean; summary: string | null; parts: Part[]; hidden: number; canWrite: boolean }
interface Forecast { month: string; low: string | null; high: string | null; months: number }
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const shift = (day: string, by: number, last = false) => new Date(Date.UTC(Number(day.slice(0, 4)), Number(day.slice(5, 7)) - 1 + by + (last ? 1 : 0), last ? 0 : 1)).toISOString().slice(0, 10)
const month = computed(() => (/^\d{4}-(0[1-9]|1[0-2])$/.test(String(route.query.month)) ? `${route.query.month}-01` : shift(today(), -1)))
const title = (day: string) => new Intl.DateTimeFormat('en-GB', { month: 'long', year: 'numeric', timeZone: 'UTC' }).format(new Date(day))
const { data, error } = useQuery({ queryKey: computed(() => ['figure-review', month.value]), queryFn: () => get<Review>(`/api/figure-review?month=${month.value}`) })
const figures = useQuery(figuresQuery)
const form = reactive({ summary: '', parts: [] as { figure: string; note: string }[] })
const original = ref('')
watch(data, (r) => {
  if (!r) return
  form.summary = r.summary ?? ''
  form.parts = r.parts.map((p) => ({ figure: p.figure, note: p.note ?? '' }))
  original.value = JSON.stringify(form)
}, { immediate: true })
const dirty = computed(() => !!data.value && JSON.stringify(form) !== original.value)
const figure = (key: string) => figures.data.value?.find((f) => f.key === key)
const free = computed(() => (figures.data.value ?? []).filter((f) => !form.parts.some((p) => p.figure === f.key)))
const adding = ref('')
watch(adding, (key) => { if (key) { form.parts.push({ figure: key, note: '' }); adding.value = '' } })
const widget = (kind: Widget['kind'], key: string): Widget => ({ kind, title: null, figure: key, report: null, answers: {}, look: kind === 'TREND' ? 'BAR' : null, width: 1, height: 1 })
const thisMonth = computed(() => ({ preset: 'CUSTOM', from: month.value, to: shift(month.value, 0, true) }))
const year = computed(() => ({ preset: 'CUSTOM', from: shift(month.value, -11), to: shift(month.value, 0, true) }))
const forecasts = useQueries({ queries: computed(() => form.parts.map((p) => ({ queryKey: ['list', 'forecast', p.figure, month.value], queryFn: () => get<Forecast>(`/api/figures/${p.figure}/forecast?after=${month.value}`), retry: false }))) })
const go = (by: number) => { if (mayLeave()) void router.replace({ query: { month: shift(month.value, by).slice(0, 7) } }) }
async function save() {
  if (await attempt(() => put('/api/figure-review', { month: month.value, summary: form.summary, parts: form.parts }), 'Review saved')) await client.invalidateQueries({ queryKey: ['figure-review'] })
}
const print = () => window.print()
const mayLeave = () => !dirty.value || window.confirm('Leave without saving your changes?')
onBeforeRouteLeave(mayLeave)
</script>

<template>
  <PageHeader :title="`Review of ${title(month)}`" :note="company?.name">
    <div class="flex flex-wrap gap-2 print:hidden">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Month before" @click="go(-1)" />
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Next month" :disabled="month >= shift(today(), 0)" @click="go(1)" />
      <UButton color="neutral" variant="outline" icon="i-lucide-printer" @click="print">Print</UButton>
      <UButton v-if="data?.canWrite" :disabled="!dirty && data.saved || !form.parts.length" @click="save">Save</UButton>
    </div>
  </PageHeader>
  <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data || !figures.data.value" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <UEmpty v-else-if="!form.parts.length && !free.length" icon="i-lucide-target" title="No figures for you" description="Your role does not include any business figures." class="max-w-3xl" />
  <div v-else class="max-w-5xl space-y-6">
    <section class="panel p-5" aria-label="Summary">
      <FormField v-if="data.canWrite" v-slot="f" label="The month in a few sentences" class="print:hidden"><textarea :id="f.id" v-model="form.summary" class="input" rows="3" maxlength="5000" placeholder="What went well, what did not, and what we do next" /></FormField>
      <p class="whitespace-pre-wrap break-words" :class="data.canWrite && 'hidden print:block'">{{ form.summary || 'No summary was written.' }}</p>
      <p v-if="data.hidden" class="mt-2 text-sm text-quiet">{{ data.hidden === 1 ? 'One figure is' : `${data.hidden} figures are` }} left out, as your role does not include {{ data.hidden === 1 ? 'it' : 'them' }}. The summary is hidden too.</p>
    </section>
    <section v-for="(p, i) in form.parts" :key="p.figure" class="break-inside-avoid" :aria-label="figure(p.figure)?.title">
      <div class="grid gap-4 md:grid-cols-[17rem_minmax(0,1fr)] print:grid-cols-[14rem_minmax(0,1fr)]">
        <WidgetCard :widget="widget('NUMBER', p.figure)" :days="thisMonth" />
        <div class="h-56"><WidgetCard :widget="widget('TREND', p.figure)" :days="year" /></div>
      </div>
      <p v-if="figure(p.figure) && forecasts[i]?.data" class="mt-2 text-sm text-quiet"><template v-if="forecasts[i]!.data!.low !== null">{{ title(forecasts[i]!.data!.month) }} probably ends between {{ showFigure(figure(p.figure)!, forecasts[i]!.data!.low) }} and {{ showFigure(figure(p.figure)!, forecasts[i]!.data!.high) }}, going by the last {{ forecasts[i]!.data!.months }} months without looking at seasons. About 2 of 10 months end outside.</template><template v-else>There are too few finished months to say what comes next.</template></p>
      <div v-if="data.canWrite" class="mt-2 flex items-start gap-2 print:hidden">
        <textarea v-model="p.note" class="input" rows="2" maxlength="5000" :aria-label="`Words about ${figure(p.figure)?.title}`" placeholder="Why is it so?" />
        <UButton color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Take out ${figure(p.figure)?.title}`" @click="form.parts.splice(i, 1)" />
      </div>
      <p v-if="p.note" class="mt-2 whitespace-pre-wrap break-words" :class="data.canWrite && 'hidden print:block'">{{ p.note }}</p>
    </section>
    <FormField v-if="data.canWrite && free.length && form.parts.length < 30" v-slot="f" label="Add a figure" class="max-w-sm print:hidden"><select :id="f.id" v-model="adding" class="input"><option value="">Choose…</option><option v-for="x in free" :key="x.key" :value="x.key">{{ x.title }}</option></select></FormField>
  </div>
</template>

<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, Problem, put } from '../../core/api'
import { company, can } from '../../core/session'
import { formatDate, formatMoney, formatNumber } from '../../core/format'
import ListPage from '../../core/records/ListPage.vue'
import { newWith, typesQuery, type Values } from '../../core/records/types'
import ValueInput from '../../core/records/ValueInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { useRefresh } from './refresh'

interface Card { id: string; version: number; stageId: string; name: string; customer: string; value: string | null; chance: string; expectedOn: string | null; nextStep: string | null; nextStepOn: string | null; owner: string | null; days: number; alerts: string[]; overdue: boolean }
interface Column { id: string; label: string; chance: string; count: number; value: string; weighted: string; deals: Card[] }
interface Board { pipelines: { id: string; name: string }[]; pipeline: string | null; columns: Column[] }

const route = useRoute()
const router = useRouter()
const refresh = useRefresh()
const types = useQuery(typesQuery)
const type = computed(() => types.data.value?.find((t) => t.key === 'crm.deal'))
const asList = computed(() => route.query.as === 'list')
const pipeline = computed(() => (route.query.pipeline as string | undefined) ?? '')
const mine = computed(() => route.query.mine === '1')
const go = (query: Record<string, string | undefined>) => router.replace({ query: { ...route.query, ...query } })
const { data, error } = useQuery({
  queryKey: computed(() => ['crm', 'board', pipeline.value, mine.value]),
  queryFn: () => get<Board>(`/api/m/crm/board?mine=${mine.value}${pipeline.value ? `&pipeline=${pipeline.value}` : ''}`),
  enabled: computed(() => !asList.value),
})
const sum = (key: 'value' | 'weighted') => (data.value?.columns ?? []).reduce((all, c) => all + Number(c[key]), 0)
const count = computed(() => (data.value?.columns ?? []).reduce((all, c) => all + c.count, 0))
const movable = computed(() => !!type.value?.canEdit)
const first = computed(() => data.value?.columns[0])
const add = computed(() => (first.value ? newWith('crm.deal', { stageId: first.value.id }, { stageId: `${data.value!.pipelines.find((p) => p.id === data.value!.pipeline)?.name} / ${first.value.label}` }) : '/r/crm.deal/new'))

const dragged = ref<Card | null>(null)
const over = ref('')
// What the stage still needs, asked for in place.
const asking = ref<{ deal: Card; stage: Column; fields: string[] } | null>(null)
const answers = ref<Values>({})
const form = useForm()
const change = (deal: Card, stage: Column, values: Values = {}) => put(`/api/records/crm.deal/${deal.id}`, { version: deal.version, values: { ...values, stageId: stage.id } })
async function move(deal: Card | null, stage: Column | undefined) {
  dragged.value = null
  over.value = ''
  if (!deal || !stage || deal.stageId === stage.id) return
  try {
    await change(deal, stage)
    toast(`${deal.name} is in ${stage.label} now`)
  } catch (problem) {
    const fields = problem instanceof Problem ? Object.keys(problem.fields).filter((f) => type.value?.fields.some((x) => x.name === f && !x.readOnly)) : []
    if (fields.length && !fields.includes('stageId')) {
      answers.value = {}
      form.fields.value = {}
      form.problem.value = ''
      asking.value = { deal, stage, fields }
      return
    }
    toast(problem instanceof Error ? problem.message : 'Something went wrong.', true)
  }
  await refresh()
}
async function answer() {
  const { deal, stage } = asking.value!
  if (!(await form.submit(() => change(deal, stage, answers.value)))) return
  toast(`${deal.name} is in ${stage.label} now`)
  await stopAsking()
}
function stopAsking() {
  asking.value = null
  return refresh()
}
async function start() {
  if (await attempt(() => post('/api/m/crm/start'), 'Your first pipeline is ready')) await refresh()
}
</script>

<template>
  <template v-if="asList && type">
    <div class="mb-4"><UButton color="neutral" variant="outline" icon="i-lucide-square-kanban" @click="go({ as: undefined })">Show as board</UButton></div>
    <ListPage :type />
  </template>
  <p v-else-if="error || types.error.value" role="alert" class="panel p-5 text-bad">{{ (error ?? types.error.value)!.message }}</p>
  <template v-else>
    <PageHeader title="Deals" :note="data?.pipeline ? `${formatNumber(count)} open, worth ${formatMoney(sum('value'), company?.currencyCode)}. Weighted by chance: ${formatMoney(sum('weighted'), company?.currencyCode)}.` : undefined">
      <label class="mr-1 flex min-h-9 items-center gap-2 text-sm"><input type="checkbox" :checked="mine" @change="go({ mine: mine ? undefined : '1' })" />Only mine</label>
      <select v-if="data && data.pipelines.length > 1" class="input w-auto max-w-48" aria-label="Pipeline" :value="data.pipeline" @change="go({ pipeline: ($event.target as HTMLSelectElement).value })"><option v-for="p in data.pipelines" :key="p.id" :value="p.id">{{ p.name }}</option></select>
      <UButton color="neutral" variant="outline" icon="i-lucide-list" @click="go({ as: 'list' })">Show as list</UButton>
      <UButton v-if="type?.canCreate" icon="i-lucide-plus" :to="add">Add deal</UButton>
    </PageHeader>
    <div v-if="!data" class="flex gap-4 overflow-hidden" aria-label="Loading"><USkeleton v-for="i in 4" :key="i" class="h-72 w-72 shrink-0 rounded-xl" /></div>
    <UEmpty v-else-if="!data.pipeline" class="panel py-14" variant="naked" icon="i-lucide-square-kanban" title="No pipeline yet" description="A pipeline is the row of steps a deal goes through. Start with a ready one and change it as you like.">
      <template v-if="can('crm.pipeline.create')" #actions><UButton @click="start">Make the first pipeline</UButton></template>
    </UEmpty>
    <div v-else class="flex snap-x items-stretch gap-4 overflow-x-auto pb-3 sm:snap-none">
      <section
        v-for="stage in data.columns" :key="stage.id" class="w-72 shrink-0 snap-start sm:w-auto sm:max-w-96 sm:min-w-60 sm:flex-1 rounded-xl border bg-raised/70 p-3 transition-colors" :class="over === stage.id ? 'border-brand' : 'border-transparent'" :aria-label="stage.label"
        @dragover.prevent="over = stage.id" @dragleave.self="over = ''" @drop.prevent="move(dragged, stage)"
      >
        <h2 class="flex items-center justify-between gap-2 text-sm font-semibold"><span class="min-w-0 truncate">{{ stage.label }}</span><UBadge color="neutral" variant="outline" class="rounded-full bg-panel tabular-nums">{{ formatNumber(stage.count) }}</UBadge></h2>
        <p class="mt-0.5 mb-3 text-sm text-quiet tabular-nums">{{ formatMoney(stage.value) }}<template v-if="Number(stage.value)"> at {{ formatNumber(stage.chance) }}%</template></p>
        <ul class="space-y-2">
          <li v-for="deal in stage.deals" :key="deal.id" class="panel p-3 text-sm transition-shadow hover:shadow-md" :class="movable && 'cursor-grab'" :draggable="movable" @dragstart="dragged = deal" @dragend="dragged = null; over = ''">
            <RouterLink :to="`/r/crm.deal/${deal.id}`" class="block font-medium break-words hover:underline" draggable="false">{{ deal.name }}</RouterLink>
            <p class="truncate text-quiet">{{ deal.customer }}</p>
            <p v-if="deal.value || deal.expectedOn" class="mt-1.5 flex flex-wrap justify-between gap-x-3 tabular-nums"><span>{{ formatMoney(deal.value) }}</span><span :class="deal.overdue ? 'text-bad' : 'text-quiet'">{{ deal.overdue ? 'was due ' : '' }}{{ formatDate(deal.expectedOn) }}</span></p>
            <p v-if="deal.nextStep" class="mt-1.5 flex items-start gap-1.5"><UIcon name="i-lucide-arrow-right" class="mt-0.5 size-4 shrink-0 text-quiet" /><span class="min-w-0 break-words">{{ deal.nextStep }}<span v-if="deal.nextStepOn" class="text-quiet">, {{ formatDate(deal.nextStepOn) }}</span></span></p>
            <p v-for="a in deal.alerts" :key="a" class="mt-1.5 flex items-start gap-1.5"><UIcon name="i-lucide-triangle-alert" class="mt-0.5 size-4 shrink-0 text-warning" />{{ a }}</p>
            <p class="mt-1.5 truncate text-xs text-quiet">{{ deal.days === 0 ? 'Here since today' : deal.days === 1 ? '1 day here' : `${deal.days} days here` }}<template v-if="deal.owner">, {{ deal.owner }}</template></p>
            <select v-if="movable" class="input mt-2" :aria-label="`Move ${deal.name}`" :value="stage.id" @change="move(deal, data.columns.find((c) => c.id === ($event.target as HTMLSelectElement).value)); ($event.target as HTMLSelectElement).value = stage.id"><option v-for="s in data.columns" :key="s.id" :value="s.id">{{ s.label }}</option></select>
          </li>
        </ul>
        <p v-if="!stage.deals.length" class="rounded-lg border border-dashed border-line px-3 py-6 text-center text-sm text-quiet">No deals here</p>
        <p v-if="stage.count > stage.deals.length" class="mt-2 text-sm text-quiet">The first {{ stage.deals.length }} are shown. Use the list to see all.</p>
      </section>
    </div>
    <ModalDialog v-if="asking" :title="`${asking.stage.label} needs a little more`" @close="stopAsking">
      <form class="space-y-4" novalidate @submit.prevent="answer">
        <p class="text-sm text-quiet">Fill this in, and {{ asking.deal.name }} moves on.</p>
        <FormField v-for="f in type!.fields.filter((x) => asking!.fields.includes(x.name))" :key="f.name" v-slot="x" :label="f.title" :error="form.fields.value[f.name]"><ValueInput :id="x.id" v-model="answers[f.name]" :field="f" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
        <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Move to {{ asking.stage.label }}</UButton>
      </form>
    </ModalDialog>
  </template>
</template>

<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { get, post, put } from '../../core/api'
import { formatDate } from '../../core/format'
import type { One } from '../../core/records/types'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import PageProblem from '../../core/ui/PageProblem.vue'
import { attempt } from '../../core/ui/toast'
import { RESULTS, many } from './kit'

/** An inspection with one large answer for each question. What is not good becomes a defect. */
interface Line { id: string; text: string; must: boolean; result: string | null; note: string | null; defectId: string | null }
const id = useRoute().params.id as string
const client = useQueryClient()
const { data: one, error } = useQuery({ queryKey: ['record', 'construction.inspection', id], queryFn: () => get<One>(`/api/records/construction.inspection/${id}`) })
const r = computed(() => one.value?.record)
const lines = computed(() => (r.value?.values.lines ?? []) as Line[])
const works = computed(() => r.value?.values.state === 'OPEN' && !r.value.archived && can('construction.inspection.edit'))
const missing = computed(() => lines.value.filter((l) => l.must && !l.result).length)
const refresh = () => Promise.all(['record', 'list', 'construction'].map((k) => client.invalidateQueries({ queryKey: [k] })))
const say = (i: number, result: string | null, note: string | null) => attempt(async () => { await put(`/api/construction/inspections/${id}/lines/${i}`, { result, note }); await refresh() })
const finish = () => attempt(async () => { await post(`/api/records/construction.inspection/${id}/actions/finish`); await refresh() }, 'Done')
</script>

<template>
  <PageProblem v-if="error && !r" :text="error.message" />
  <USkeleton v-else-if="!r" class="h-96 max-w-2xl rounded-xl" aria-label="Loading" />
  <template v-else>
    <PageHeader :title="r.labels.checklistId ?? 'Inspection'" :note="[r.values.place, formatDate(r.values.date as string)].filter(Boolean).join(', ')" :back="{ to: `/construction/site/${r.values.projectId}`, title: r.labels.projectId ?? 'The site' }" />
    <div class="max-w-2xl space-y-3 text-sm">
      <ol class="space-y-3"><li v-for="(l, i) in lines" :key="l.id" class="panel p-4"><fieldset :disabled="!works"><legend class="float-left mb-3 w-full text-base font-medium">{{ l.text }}<span v-if="l.must" class="text-sm font-normal text-quiet"> (required)</span></legend>
        <div class="clear-both grid grid-cols-3 gap-2"><label v-for="[k, t] in RESULTS" :key="k" class="flex min-h-11 items-center justify-center rounded-md border px-2 text-center has-focus-visible:outline-2" :class="[l.result === k ? (k === 'BAD' ? 'border-(--ui-error) bg-error/10 font-semibold' : k === 'GOOD' ? 'border-(--ui-success) bg-success/10 font-semibold' : 'border-brand bg-brand/10 font-semibold') : 'border-line', works && 'cursor-pointer hover:bg-canvas']"><input type="radio" class="sr-only" :name="l.id" :checked="l.result === k" @change="say(i, k, l.note)">{{ t }}</label></div>
        <input v-if="l.result === 'BAD' || l.note" class="input mt-3" maxlength="1000" :aria-label="`Note: ${l.text}`" placeholder="What exactly?" :value="l.note" @change="say(i, l.result, ($event.target as HTMLInputElement).value)"></fieldset>
        <RouterLink v-if="l.defectId" :to="`/r/construction.defect/${l.defectId}`" class="link mt-2 inline-block">The defect</RouterLink></li></ol>
      <div v-if="works" class="flex flex-wrap items-center justify-between gap-3"><p class="text-quiet">{{ missing ? `${many(missing, 'answer is', 'answers are')} missing` : 'What is not good becomes a defect.' }}</p><UButton size="lg" class="min-h-11" :disabled="missing > 0" @click="finish">Finish</UButton></div>
      <p v-else class="panel p-4">{{ Number(r.values.bad) ? `${many(Number(r.values.bad), 'thing was', 'things were')} not good.` : 'Everything was good.' }} <RouterLink :to="`/r/construction.inspection/${id}`" class="link">Open the form</RouterLink></p>
    </div>
  </template>
</template>

<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, put } from '../../core/api'
import { formatMoment } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Answer { enrolment: string; student: string; name: string; text: string | null; state: string | null; comment: string | null; at: string | null }
const STATE: Record<string, string> = { IN: 'Handed in', GOOD: 'Good', AGAIN: 'Do it again', MISSING: 'Missing' }
const client = useQueryClient()
const { data: d } = useQuery({ queryKey: computed(() => ['side', 'homework', props.record.id]), queryFn: () => get<{ online: boolean; canEdit: boolean; answers: Answer[] }>(`/api/school/homework/${props.record.id}`), refetchOnWindowFocus: false })
const rows = ref<Record<string, { state: string; comment: string }>>({})
watch(d, (x) => { if (x) rows.value = Object.fromEntries(x.answers.map((a) => [a.enrolment, { state: a.state ?? '', comment: a.comment ?? '' }])) }, { immediate: true })
const done = computed(() => Object.values(rows.value).filter((r) => r.state === 'IN' || r.state === 'GOOD').length)
const all = () => { for (const r of Object.values(rows.value)) if (!r.state) r.state = 'IN' }
const form = useForm()
async function save() { if (await form.submit(() => put(`/api/school/homework/${props.record.id}`, { answers: Object.entries(rows.value).map(([enrolment, r]) => ({ enrolment, state: r.state || null, comment: r.comment.trim() || null })) }))) { toast('Saved'); await client.invalidateQueries({ queryKey: ['side', 'homework'] }) } }
</script>

<template>
  <section v-if="d" class="panel p-4 text-sm" aria-label="Who did it">
    <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Who did it</h2><span class="text-quiet">{{ done }} of {{ d.answers.length }}</span></div>
    <form class="mt-2" novalidate @submit.prevent="save">
      <ul class="max-h-120 divide-y divide-line overflow-y-auto"><li v-for="a in d.answers" :key="a.enrolment" class="space-y-1.5 py-2.5"><div class="flex items-center justify-between gap-2"><RouterLink :to="`/r/school.student/${a.student}`" class="min-w-0 truncate hover:underline">{{ a.name }}</RouterLink><select v-if="rows[a.enrolment]" v-model="rows[a.enrolment]!.state" class="input w-32 shrink-0 py-1" :disabled="!d.canEdit" :aria-label="`Homework of ${a.name}`"><option value="">Nothing yet</option><option v-for="(t, k) in STATE" :key="k" :value="k">{{ t }}</option></select></div>
        <details v-if="a.text"><summary class="cursor-pointer text-xs text-brand">Read the answer, {{ formatMoment(a.at) }}</summary><p class="mt-1 rounded-md bg-canvas p-2 break-words whitespace-pre-line">{{ a.text }}</p></details><input v-if="rows[a.enrolment] && (a.text || rows[a.enrolment]!.state === 'AGAIN' || rows[a.enrolment]!.comment)" v-model="rows[a.enrolment]!.comment" class="input py-1" maxlength="500" placeholder="Comment" :disabled="!d.canEdit" :aria-label="`Comment for ${a.name}`"></li></ul>
      <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div v-if="d.canEdit && d.answers.length" class="mt-3 flex gap-2"><UButton type="submit" size="sm" :loading="form.busy.value">Save</UButton><UButton type="button" size="sm" color="neutral" variant="outline" @click="all">All did it</UButton></div>
    </form>
  </section>
</template>

<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatNumber, today } from '../../core/format'
import { listWith } from '../../core/records/address'
import { newWith } from '../../core/records/types'
import { can } from '../../core/session'
import FileButton from '../../core/ui/FileButton.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import PageProblem from '../../core/ui/PageProblem.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import DefectDialog from './DefectDialog.vue'
import { INCIDENTS, WORDS, many, type Overview, type Row } from './kit'

/** One building site, for whoever stands on it with a phone. */
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const id = route.params.id as string
const { data: s, error } = useQuery({ queryKey: ['construction', 'site', id], queryFn: () => get<Overview>(`/api/construction/projects/${id}`), refetchInterval: 60_000 })
const refresh = () => client.invalidateQueries({ queryKey: ['construction'] })
const fresh = (type: string, more: Record<string, unknown> = {}) => newWith(type, { projectId: id, ...more }, { projectId: s.value?.name ?? '' })
const all = (type: string) => listWith(type, [{ field: 'projectId', operator: 'is', value: id }])
const defect = ref(false)
const plan = ref(false)
const sheet = reactive({ code: '', name: '', trade: '', revision: 'A' })
const file = ref<File | null>(null)
const form = useForm()
async function saveDrawing() {
  if (!file.value) { form.problem.value = 'Choose the file of the drawing.'; return }
  const body = new FormData()
  body.append('file', file.value)
  for (const [k, x] of Object.entries(sheet)) if (x) body.append(k, x)
  if (!(await form.submit(() => post(`/api/construction/projects/${id}/drawings`, body)))) return
  toast('Everybody sees this drawing now')
  plan.value = false
  file.value = null
  await refresh()
}
async function measure() { let to = ''; if (await attempt(async () => { to = (await post<{ id: string }>(`/api/construction/projects/${id}/measure`)).id }, 'Look at it, then approve it')) { await refresh(); await router.push(`/r/projects.measurement/${to}`) } }
const lists = computed(() => {
  const x = s.value
  if (!x) return []
  const row = (type: string, r: Row, about = r.about) => ({ ...r, to: `/r/${type}/${r.id}`, about })
  return [
    { type: 'construction.question', title: 'Questions', none: 'No open question.', button: 'Ask something', rows: x.questions.map((r) => row('construction.question', r)) },
    { type: 'construction.variation', title: 'Variations', none: 'Nothing changed yet.', button: 'Write a variation', rows: x.variations.map((r) => row('construction.variation', r)) },
    { type: 'construction.inspection', title: 'Inspections', none: 'Nothing was inspected yet.', button: 'Inspect something', rows: x.inspections.map((r) => ({ ...row('construction.inspection', r), to: `/construction/inspection/${r.id}` })) },
    { type: 'construction.incident', title: 'Safety', none: 'Nothing was reported.', button: 'Report something', rows: x.incidents.map((r) => row('construction.incident', r, INCIDENTS[r.about ?? ''] ?? null)) },
  ].filter((l) => can(`${l.type}.view`))
})
const word = (type: string, r: Row) => (type === 'construction.inspection' && r.state === 'DONE' ? (r.late ? 'Not all good' : 'Good') : WORDS[r.state])
</script>

<template>
  <PageProblem v-if="error && !s" :text="error.message" />
  <USkeleton v-else-if="!s" class="h-96 rounded-xl" aria-label="Loading" />
  <template v-else>
    <PageHeader :title="s.name" :note="[s.client, s.address].filter(Boolean).join(', ')" :back="{ to: '/construction/sites', title: 'Building sites' }"><UButton v-if="s.seesMoney" color="neutral" variant="outline" icon="i-lucide-scale" :to="`/construction/cost/${id}`">Budget and cost</UButton><UButton v-if="can('projects.project.view')" color="neutral" variant="outline" icon="i-lucide-folder-kanban" :to="`/r/projects.project/${id}`">Project</UButton></PageHeader>
    <div class="mb-5 flex flex-wrap gap-2 text-sm">
      <UButton v-if="can('construction.sheet.create')" size="lg" icon="i-lucide-notebook-pen" class="min-h-11" :to="fresh('construction.sheet', { date: today() })">Write today down</UButton>
      <UButton v-if="can('construction.defect.create')" size="lg" color="neutral" variant="outline" icon="i-lucide-camera" class="min-h-11" @click="defect = true">New defect</UButton>
    </div>
    <dl class="mb-5 grid grid-cols-2 gap-3 text-sm lg:grid-cols-4">
      <div class="panel p-4"><dt class="text-quiet">Ready by</dt><dd class="mt-1 text-lg font-semibold" :class="s.endsOn && s.endsOn < today() && 'text-bad'">{{ s.endsOn ? formatDate(s.endsOn) : 'Not said' }}</dd></div>
      <div class="panel p-4"><dt class="text-quiet">Days without an accident</dt><dd class="mt-1 text-lg font-semibold">{{ s.safeDays ?? 'Not begun' }}</dd></div>
      <div class="panel p-4"><dt class="text-quiet">Open defects</dt><dd class="mt-1 text-lg font-semibold">{{ s.defects.length }}<span v-if="s.defects.some((d) => d.late)" class="text-sm font-normal text-bad">, {{ s.defects.filter((d) => d.late).length }} late or urgent</span></dd></div>
      <div class="panel p-4"><dt class="text-quiet">Waiting for an answer</dt><dd class="mt-1 text-lg font-semibold">{{ [...s.questions, ...s.variations].filter((q) => q.state === 'SENT').length }}</dd></div>
    </dl>
    <div class="grid grid-cols-1 gap-5 text-sm xl:grid-cols-2">
      <section class="panel p-5" aria-label="Defects"><div class="flex items-center justify-between gap-3"><h2 class="text-base font-semibold">Defects</h2><RouterLink :to="all('construction.defect')" class="link">All of them</RouterLink></div>
        <p v-if="!s.defects.length" class="mt-2 text-quiet">Nothing has to be repaired.</p>
        <ul v-else class="mt-2 divide-y divide-line"><li v-for="d in s.defects.slice(0, 8)" :key="d.id"><RouterLink :to="`/r/construction.defect/${d.id}`" class="flex justify-between gap-3 py-2.5 hover:text-brand"><span class="min-w-0"><span class="font-medium">{{ d.name }}</span><span class="block text-quiet">{{ d.about }}</span></span><span class="shrink-0 text-right text-xs" :class="d.late ? 'text-bad' : 'text-quiet'">{{ WORDS[d.state] }}<span v-if="d.due" class="block">until {{ formatDate(d.due) }}</span></span></RouterLink></li></ul></section>

      <section class="panel p-5" aria-label="Drawings"><div class="flex items-center justify-between gap-3"><h2 class="text-base font-semibold">Drawings to build from</h2><button v-if="can('construction.drawing.create')" type="button" class="link" @click="plan = true">Add a drawing</button></div>
        <p v-if="!s.drawings.length" class="mt-2 text-quiet">No drawing yet.</p>
        <ul v-else class="mt-2 divide-y divide-line"><li v-for="d in s.drawings" :key="d.id"><RouterLink :to="`/construction/drawing/${d.id}`" class="flex justify-between gap-3 py-2.5 hover:text-brand"><span><span class="font-medium">{{ d.code }}</span> {{ d.name }}<span v-if="d.trade" class="block text-quiet">{{ d.trade }}</span></span><span class="shrink-0 text-right text-xs text-quiet">Revision {{ d.revision }}<span class="block">{{ formatDate(d.issuedOn) }}</span></span></RouterLink></li></ul></section>

      <section v-if="can('construction.sheet.view')" class="panel p-5" aria-label="Day sheets"><div class="flex items-center justify-between gap-3"><h2 class="text-base font-semibold">Day sheets</h2><RouterLink :to="all('construction.sheet')" class="link">All of them</RouterLink></div>
        <p v-if="!s.sheets.length" class="mt-2 text-quiet">No day was written down yet.</p>
        <ul v-else class="mt-2 divide-y divide-line"><li v-for="d in s.sheets" :key="d.id"><RouterLink :to="`/r/construction.sheet/${d.id}`" class="flex justify-between gap-3 py-2.5 hover:text-brand"><span class="font-medium">{{ formatDate(d.date) }}</span><span class="text-quiet">{{ formatNumber(d.hours, 0) }} hours, {{ d.state === 'OPEN' ? 'to approve' : 'approved' }}</span></RouterLink></li></ul>
        <p v-if="s.unmeasured && can('projects.measurement.create')" class="mt-3 flex flex-wrap items-center justify-between gap-3 rounded-md bg-brand/10 p-3"><span>{{ many(s.unmeasured, 'line') }} of approved work {{ s.unmeasured === 1 ? 'is' : 'are' }} not measured yet.</span><UButton size="sm" icon="i-lucide-ruler" @click="measure">Make a measurement</UButton></p></section>

      <section v-for="l in lists" :key="l.type" class="panel p-5" :aria-label="l.title"><div class="flex items-center justify-between gap-3"><h2 class="text-base font-semibold">{{ l.title }}</h2><RouterLink v-if="can(`${l.type}.create`)" :to="fresh(l.type)" class="link">{{ l.button }}</RouterLink></div>
        <p v-if="!l.rows.length" class="mt-2 text-quiet">{{ l.none }}</p>
        <ul v-else class="mt-2 divide-y divide-line"><li v-for="r in l.rows.slice(0, 6)" :key="r.id"><RouterLink :to="r.to" class="flex justify-between gap-3 py-2.5 hover:text-brand"><span class="min-w-0"><span class="font-medium">{{ r.name }}</span><span v-if="r.about" class="block text-quiet">{{ r.about }}</span></span><span class="shrink-0 text-right text-xs" :class="r.late ? 'text-bad' : 'text-quiet'">{{ word(l.type, r) }}<span v-if="r.due" class="block">{{ formatDate(r.due) }}</span></span></RouterLink></li></ul></section>

      <section v-if="s.machines.length" class="panel p-5" aria-label="Machines"><h2 class="text-base font-semibold">Machines here</h2><ul class="mt-2 divide-y divide-line"><li v-for="m in s.machines" :key="m.id"><RouterLink :to="`/r/construction.machine/${m.id}`" class="flex justify-between gap-3 py-2.5 hover:text-brand"><span class="font-medium">{{ m.name }}</span><span class="text-right text-xs" :class="m.soon || m.state === 'BROKEN' ? 'text-bad' : 'text-quiet'">{{ m.state === 'BROKEN' ? 'Broken' : m.hiredUntil ? `Give back by ${formatDate(m.hiredUntil)}` : m.checkOn ? `Safety check ${formatDate(m.checkOn)}` : 'Ready' }}</span></RouterLink></li></ul></section>
    </div>
    <DefectDialog v-if="defect" :project="id" @close="defect = false" @done="defect = false; refresh()" />
    <ModalDialog v-if="plan" title="Add a drawing" @close="plan = false"><form class="space-y-4 text-sm" novalidate @submit.prevent="saveDrawing"><p class="text-quiet">With the number of a drawing that is here already, the new one replaces it.</p><p class="flex items-center gap-3"><FileButton label="Picture or PDF" accept="image/*,application/pdf" @change="file = ($event.target as HTMLInputElement).files?.[0] ?? null" /><span v-if="file" class="break-all text-quiet">{{ file.name }}</span></p><div class="grid grid-cols-2 gap-3"><TextField v-model="sheet.code" label="Number" required maxlength="60" :error="form.fields.value.code" /><TextField v-model="sheet.revision" label="Revision" required maxlength="20" :error="form.fields.value.revision" /></div><TextField v-model="sheet.name" label="Name" required maxlength="200" :error="form.fields.value.name" /><TextField v-model="sheet.trade" label="Trade" placeholder="Such as Structure" maxlength="100" /><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Save</UButton></div></form></ModalDialog>
  </template>
</template>

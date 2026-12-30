<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { get, post, put } from '../../core/api'
import { formatDate, formatNumber, today } from '../../core/format'
import { newWith } from '../../core/records/types'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { KINDS, average, readMark, showMark, termOf, type Course, type Given, type Klass, type Test, type Year } from './kit'

/** A grid of marks that works like a sheet: arrow keys and Enter move, and everything is saved at once. */
interface Row { enrolment: string; student: string; name: string; roll: number | null; marks: Given[]; average: string | null; grade: string | null }
interface Sheet { course: string; name: string; tests: Test[]; rows: Row[]; average: string | null; canEdit: boolean }
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const asked = computed(() => String(route.query.course ?? ''))
const { data: years } = useQuery({ queryKey: ['school', 'years'], queryFn: () => get<Year[]>('/api/school/years'), staleTime: 60_000 })
const year = computed(() => years.value?.find((y) => y.id === route.query.year) ?? years.value?.find((y) => y.now) ?? years.value?.[0])
const { data: classes } = useQuery({ queryKey: computed(() => ['school', 'classes', year.value?.id]), queryFn: () => get<Klass[]>(`/api/school/classes?year=${year.value!.id}`), enabled: computed(() => !!year.value) })
const { data: course } = useQuery({ queryKey: computed(() => ['record', 'school.course', asked.value, 'marks']), queryFn: async () => (await get<{ record: { values: { classId: string | { id: string } } } }>(`/api/records/school.course/${asked.value}`)).record.values, enabled: computed(() => !!asked.value && !route.query.klass) })
const klass = computed(() => { const given = course.value?.classId; return String(route.query.klass || (typeof given === 'object' ? given?.id : given) || (asked.value ? '' : (classes.value?.find((c) => c.mine) ?? classes.value?.[0])?.id) || '') })
const { data: courses } = useQuery({ queryKey: computed(() => ['school', 'courses', klass.value]), queryFn: () => get<Course[]>(`/api/school/courses?klass=${klass.value}`), enabled: computed(() => !!klass.value) })
const mine = computed(() => courses.value?.filter((c) => c.mine) ?? [])
const chosen = computed(() => asked.value || mine.value[0]?.id || '')
const term = computed(() => (route.query.term === 'all' ? undefined : (year.value?.terms.find((t) => t.id === route.query.term) ?? termOf(year.value?.terms ?? [], today()))))
const from = computed(() => term.value?.firstDay ?? year.value?.firstDay)
const to = computed(() => term.value?.lastDay ?? year.value?.lastDay)
const { data: d, error } = useQuery({ queryKey: computed(() => ['school', 'marks', chosen.value, from.value, to.value]), queryFn: () => get<Sheet>(`/api/school/marks?course=${chosen.value}&from=${from.value}&to=${to.value}`), enabled: computed(() => !!chosen.value && !!from.value), refetchOnWindowFocus: false })
const go = (query: Record<string, string | undefined>) => void router.replace({ query: { ...route.query, ...query } })

const typed = ref<Record<string, Record<string, string>>>({})
const changed = ref(new Set<string>())
watch(d, (s) => { if (s) { typed.value = Object.fromEntries(s.rows.map((r) => [r.enrolment, Object.fromEntries(s.tests.map((t) => [t.id, showMark(r.marks.find((m) => m.exam === t.id))]))])); changed.value = new Set() } }, { immediate: true })
function type(row: string, test: string, value: string) { typed.value[row]![test] = value; changed.value.add(`${row}|${test}`) }
const wrong = (row: string, t: Test) => readMark(typed.value[row]?.[t.id] ?? '', t.most) === undefined
const anyWrong = computed(() => !!d.value?.rows.some((r) => d.value!.tests.some((t) => wrong(r.enrolment, t))))
const mean = (row: Row) => average(d.value!.tests, typed.value[row.enrolment] ?? {})
const ofTest = (t: Test) => { const all = d.value!.rows.map((r) => readMark(typed.value[r.enrolment]?.[t.id] ?? '', t.most)).filter((m) => m && (m.points !== null || m.missed)); return all.length ? all.reduce((sum, m) => sum + Number(m!.points ?? 0), 0) / all.length : null }
function move(event: KeyboardEvent, row: number, column: number) {
  const step = { ArrowUp: [-1, 0], ArrowDown: [1, 0], Enter: [event.shiftKey ? -1 : 1, 0] }[event.key]
  if (!step) return
  event.preventDefault()
  const next = document.querySelector<HTMLInputElement>(`[data-cell="${row + step[0]!}-${column + step[1]!}"]`)
  next?.focus()
  next?.select()
}
const form = useForm()
async function save() {
  if (anyWrong.value) { form.problem.value = 'Some marks are not a number, or more than the full marks. They have a red edge.'; return }
  const marks = [...changed.value].map((k) => { const [enrolment, exam] = k.split('|') as [string, string]; const old = d.value!.rows.find((r) => r.enrolment === enrolment)?.marks.find((m) => m.exam === exam); return { enrolment, exam, ...readMark(typed.value[enrolment]![exam]!, d.value!.tests.find((t) => t.id === exam)!.most)!, remark: old?.remark ?? null } })
  if (!(await form.submit(() => put('/api/school/marks', { course: chosen.value, marks })))) return
  toast('Marks saved')
  await client.invalidateQueries({ queryKey: ['school'] })
}
async function publish(t: Test) { if (await attempt(() => post(`/api/records/school.exam/${t.id}/actions/${t.published ? 'hide' : 'publish'}`), t.published ? 'Families do not see these marks any more' : 'Families see these marks now')) await client.invalidateQueries({ queryKey: ['school'] }) }

const noting = ref<{ row: Row; test: Test } | null>(null)
const remark = ref('')
function note(row: Row, test: Test) { noting.value = { row, test }; remark.value = row.marks.find((m) => m.exam === test.id)?.remark ?? '' }
async function saveNote() {
  const { row, test } = noting.value!
  const ok = await form.submit(() => put('/api/school/marks', { course: chosen.value, marks: [{ enrolment: row.enrolment, exam: test.id, ...(readMark(typed.value[row.enrolment]![test.id]!, test.most) ?? { points: null, missed: false }), remark: remark.value.trim() || null }] }))
  if (ok) { noting.value = null; await client.invalidateQueries({ queryKey: ['school'] }) }
}
const leave = () => !changed.value.size || window.confirm('Leave without saving the marks?')
onBeforeRouteLeave(leave)
onBeforeRouteUpdate(leave)
</script>

<template>
  <PageHeader title="Marks" :note="d ? d.name : undefined">
    <select v-if="years && years.length > 1" :value="year?.id" class="input w-auto" aria-label="School year" @change="go({ year: ($event.target as HTMLSelectElement).value, klass: undefined, course: undefined, term: undefined })"><option v-for="y in years" :key="y.id" :value="y.id">{{ y.name }}</option></select>
    <select v-if="classes?.length" :value="klass" class="input w-auto" aria-label="Class" @change="go({ klass: ($event.target as HTMLSelectElement).value, course: undefined })"><option v-for="c in classes" :key="c.id" :value="c.id">{{ c.name }}</option></select>
    <select v-if="mine.length" :value="chosen" class="input w-auto" aria-label="Subject" @change="go({ klass, course: ($event.target as HTMLSelectElement).value })"><option v-for="c in mine" :key="c.id" :value="c.id">{{ c.subject }}</option></select>
    <select v-if="year?.terms.length" :value="term?.id ?? 'all'" class="input w-auto" aria-label="Term" @change="go({ term: ($event.target as HTMLSelectElement).value })"><option v-for="t in year.terms" :key="t.id" :value="t.id">{{ t.name }}</option><option value="all">The whole year</option></select>
  </PageHeader>
  <p v-if="error && !d" role="alert" class="text-bad">{{ error.message }}</p>
  <p v-else-if="years && !years.length" class="panel p-6 text-sm">Add a school year first. <RouterLink v-if="can('school.year.create')" to="/r/school.year/new" class="link">Add one</RouterLink></p>
  <p v-else-if="(classes && !classes.length) || (courses && !mine.length)" class="panel p-6 text-sm">{{ classes?.length ? 'You teach no subject in this class. Choose another one.' : 'There are no classes in this year yet.' }}</p>
  <USkeleton v-else-if="!d" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <template v-else>
    <div class="mb-3 flex flex-wrap items-center gap-3 text-sm"><UButton v-if="d.canEdit && can('school.exam.create')" color="neutral" variant="outline" icon="i-lucide-plus" :to="newWith('school.exam', { courseId: d.course }, { courseId: d.name })">Add a test</UButton><span v-if="d.average" class="text-quiet">Average of the class {{ formatNumber(d.average, 1) }}%</span></div>
    <p v-if="!d.tests.length" class="panel p-6 text-sm">There are no tests in {{ term?.name ?? 'this year' }} yet.</p>
    <form v-else novalidate @submit.prevent="save">
      <div class="panel overflow-x-auto"><table class="w-full text-sm">
        <caption class="sr-only">Marks of {{ d.name }}. Type a number, or x for a missed test.</caption>
        <thead><tr class="border-b border-line text-left align-bottom"><th scope="col" class="sticky left-0 z-10 bg-surface p-3">Student</th>
          <th v-for="t in d.tests" :key="t.id" scope="col" class="min-w-28 p-2 font-normal"><RouterLink :to="`/r/school.exam/${t.id}`" class="link font-medium">{{ t.name }}</RouterLink><span class="block text-xs text-quiet">{{ KINDS[t.kind] }}, {{ formatDate(t.date) }}</span><span class="block text-xs text-quiet">of {{ formatNumber(t.most) }}{{ Number(t.weight) !== 1 ? `, counts ${formatNumber(t.weight)} times` : '' }}</span>
            <button v-if="d.canEdit" type="button" class="mt-1 inline-flex items-center gap-1 rounded-full border px-2 py-0.5 text-xs" :class="t.published ? 'border-success text-success' : 'border-line text-quiet hover:text-ink'" :aria-label="t.published ? `Hide the marks of ${t.name}` : `Publish the marks of ${t.name}`" :disabled="changed.size > 0" @click="publish(t)"><UIcon :name="t.published ? 'i-lucide-eye' : 'i-lucide-eye-off'" class="size-3.5" />{{ t.published ? 'Published' : 'Publish' }}</button></th>
          <th scope="col" class="p-3 text-right">Average</th><th scope="col" class="p-3">Grade</th></tr></thead>
        <tbody><tr v-for="(r, i) in d.rows" :key="r.enrolment" class="border-b border-line last:border-0"><th scope="row" class="sticky left-0 z-10 max-w-44 truncate bg-surface p-3 text-left font-medium"><RouterLink :to="`/r/school.student/${r.student}`" class="hover:underline">{{ r.name }}</RouterLink></th>
          <td v-for="(t, j) in d.tests" :key="t.id" class="p-1.5"><div class="flex items-center gap-1"><input :value="typed[r.enrolment]?.[t.id]" :data-cell="`${i}-${j}`" class="input w-16 px-2 text-right tabular-nums" :class="wrong(r.enrolment, t) && 'border-bad'" :aria-invalid="wrong(r.enrolment, t)" :aria-label="`${r.name}, ${t.name}`" inputmode="decimal" autocomplete="off" :disabled="!d.canEdit" @input="type(r.enrolment, t.id, ($event.target as HTMLInputElement).value)" @keydown="move($event, i, j)">
            <button type="button" class="p-1" :class="r.marks.find((m) => m.exam === t.id)?.remark ? 'text-brand' : 'text-quiet opacity-40 hover:opacity-100'" :disabled="!d.canEdit" :aria-label="`Remark for ${r.name}, ${t.name}`" @click="note(r, t)"><UIcon name="i-lucide-message-square" class="size-4" /></button></div></td>
          <td class="p-3 text-right font-medium tabular-nums">{{ mean(r) === null ? '' : `${formatNumber(mean(r), 1)}%` }}</td><td class="p-3">{{ changed.size ? '' : r.grade }}</td></tr></tbody>
        <tfoot><tr class="border-t border-line text-quiet"><th scope="row" class="sticky left-0 bg-surface p-3 text-left font-normal">Average</th><td v-for="t in d.tests" :key="t.id" class="p-3 pl-4 tabular-nums">{{ ofTest(t) === null ? '' : formatNumber(ofTest(t), 1) }}</td><td colspan="2" /></tr></tfoot>
      </table></div>
      <p v-if="form.problem.value && !noting" role="alert" class="mt-3 text-sm text-bad">{{ form.problem.value }}</p>
      <div v-if="d.canEdit" class="mt-4 flex flex-wrap items-center gap-3"><UButton type="submit" :loading="form.busy.value" :disabled="!changed.size">Save marks</UButton><span class="text-sm text-quiet">Type x for a missed test. It counts as zero. An empty box does not count.</span></div>
    </form>
  </template>
  <ModalDialog v-if="noting" :title="`${noting.row.name}, ${noting.test.name}`" @close="noting = null">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="saveNote"><label class="block"><span class="mb-1.5 block font-medium">Remark</span><textarea v-model="remark" class="input min-h-20" maxlength="500" /></label><p class="text-quiet">The family reads it when the marks are published.</p>
      <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end gap-2"><UButton type="button" color="neutral" variant="outline" @click="noting = null">Cancel</UButton><UButton type="submit" :loading="form.busy.value">Save</UButton></div></form>
  </ModalDialog>
</template>

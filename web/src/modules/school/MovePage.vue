<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatNumber } from '../../core/format'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { many, type Klass, type Year } from './kit'

interface Mover { enrolment: string; student: string; name: string; roll: number | null; average: string | null; passed: boolean | null; how: string; to: string | null }
interface Next { klass: string; name: string; year: string | null; yearName: string; nextLevel: string | null; nextLevelName: string | null; students: Mover[]; targets: { id: string; name: string; level: string; year: string; free: number | null }[] }
const HOW: Record<string, string> = { UP: 'Goes up', REPEAT: 'Repeats the year', FINISHED: 'Finished the school', LEFT: 'Leaves the school', WAIT: 'Not decided yet' }
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const { data: years } = useQuery({ queryKey: ['school', 'years'], queryFn: () => get<Year[]>('/api/school/years') })
const year = computed(() => years.value?.find((y) => y.id === route.query.year) ?? years.value?.find((y) => y.now) ?? years.value?.[0])
const after = computed(() => [...(years.value ?? [])].reverse().find((y) => year.value && y.firstDay > year.value.lastDay))
const { data: classes } = useQuery({ queryKey: computed(() => ['school', 'classes', year.value?.id]), queryFn: () => get<Klass[]>(`/api/school/classes?year=${year.value!.id}`), enabled: computed(() => !!year.value) })
const { data: coming } = useQuery({ queryKey: computed(() => ['school', 'classes', after.value?.id]), queryFn: () => get<Klass[]>(`/api/school/classes?year=${after.value!.id}`), enabled: computed(() => !!after.value) })
const klass = computed(() => String(route.query.klass ?? classes.value?.find((c) => c.students)?.id ?? classes.value?.[0]?.id ?? ''))
const { data: d, error } = useQuery({ queryKey: computed(() => ['school', 'move', klass.value]), queryFn: () => get<Next>(`/api/school/move?klass=${klass.value}`), enabled: computed(() => !!klass.value), refetchOnWindowFocus: false })
const rows = ref<Record<string, { how: string; to: string }>>({})
watch(d, (n) => { if (n) rows.value = Object.fromEntries(n.students.map((s) => [s.enrolment, { how: s.how, to: s.to ?? '' }])) }, { immediate: true })
const needs = (how: string) => how === 'UP' || how === 'REPEAT'
const deciding = computed(() => Object.values(rows.value).filter((r) => r.how !== 'WAIT').length)
const form = useForm()
async function move() {
  if (Object.values(rows.value).some((r) => needs(r.how) && !r.to)) { form.problem.value = 'Choose a class for everybody who stays at the school.'; return }
  const ok = await form.submit(async () => { const n = await post<{ count: number }>('/api/school/move', Object.entries(rows.value).filter(([, r]) => r.how !== 'WAIT').map(([enrolment, r]) => ({ enrolment, how: r.how, to: needs(r.how) ? r.to : null }))); toast(`${many(n.count, 'student')} moved`) })
  if (ok) await client.invalidateQueries({ queryKey: ['school'] })
}
async function copy() { if (await attempt(() => post(`/api/school/years/${after.value!.id}/copy`, { from: year.value!.id }), 'The classes and their subjects are there')) await client.invalidateQueries({ queryKey: ['school'] }) }
const go = (query: Record<string, string | undefined>) => void router.replace({ query: { ...route.query, ...query } })
</script>

<template>
  <PageHeader title="Next school year" note="Everybody gets a class for the next year. Marks, attendance and bills of this year stay as they are.">
    <select v-if="years && years.length > 1" :value="year?.id" class="input w-auto" aria-label="School year that ends" @change="go({ year: ($event.target as HTMLSelectElement).value, klass: undefined })"><option v-for="y in years" :key="y.id" :value="y.id">{{ y.name }}</option></select>
    <select v-if="classes?.length" :value="klass" class="input w-auto" aria-label="Class" @change="go({ klass: ($event.target as HTMLSelectElement).value })"><option v-for="c in classes" :key="c.id" :value="c.id">{{ c.name }}, {{ many(c.students, 'student') }}</option></select>
  </PageHeader>
  <ol class="mb-6 grid grid-cols-1 gap-3 text-sm md:grid-cols-3">
    <li class="panel p-4"><p class="flex items-center gap-2 font-medium"><UIcon :name="after ? 'i-lucide-check' : 'i-lucide-circle'" class="size-4" :class="after ? 'text-success' : 'text-quiet'" />1. The next year</p><p class="mt-1 text-quiet">{{ after ? after.name : 'It is not there yet.' }}</p><UButton v-if="years && !after && can('school.year.create')" size="sm" class="mt-2" to="/r/school.year/new">Add the year</UButton></li>
    <li class="panel p-4"><p class="flex items-center gap-2 font-medium"><UIcon :name="coming?.length ? 'i-lucide-check' : 'i-lucide-circle'" class="size-4" :class="coming?.length ? 'text-success' : 'text-quiet'" />2. Its classes</p><p class="mt-1 text-quiet">{{ coming?.length ? many(coming.length, 'class', 'classes') : 'Make the same classes again, with their subjects and teachers.' }}</p><UButton v-if="after && classes?.length && !coming?.length" size="sm" class="mt-2" @click="copy">Copy the classes</UButton></li>
    <li class="panel p-4"><p class="flex items-center gap-2 font-medium"><UIcon name="i-lucide-circle" class="size-4 text-quiet" />3. The students</p><p class="mt-1 text-quiet">Go through one class after the other, the oldest first, so there is room for the next.</p></li>
  </ol>
  <p v-if="error && !d" role="alert" class="text-bad">{{ error.message }}</p>
  <p v-else-if="d && !d.students.length" class="panel p-6 text-sm">Nobody is waiting in {{ d.name }}. Choose another class.</p>
  <form v-else-if="d" novalidate @submit.prevent="move">
    <div class="panel overflow-x-auto"><table class="stack w-full text-sm">
      <caption class="p-4 text-left font-semibold">{{ d.name }}{{ d.nextLevelName ? `, then ${d.nextLevelName}` : ', the last level' }}</caption>
      <thead class="max-sm:sr-only!"><tr class="border-y border-line text-left"><th scope="col" class="p-3 font-medium">Student</th><th scope="col" class="p-3 text-right font-medium">Average</th><th scope="col" class="p-3 font-medium">Passed</th><th scope="col" class="p-3 font-medium">What happens</th><th scope="col" class="p-3 font-medium">New class</th></tr></thead>
      <tbody><tr v-for="s in d.students" :key="s.enrolment" class="border-b border-line last:border-0"><th scope="row" class="p-3 text-left font-medium"><RouterLink :to="`/r/school.student/${s.student}`" class="hover:underline">{{ s.name }}</RouterLink></th><td class="p-3 text-right tabular-nums" data-label="Average">{{ s.average === null ? '' : `${formatNumber(s.average, 1)}%` }}</td><td class="p-3" data-label="Passed" :class="s.passed === false && 'text-bad'">{{ s.passed === null ? 'No marks' : s.passed ? 'Yes' : 'No' }}</td>
        <td class="p-2" data-label="What happens"><select v-if="rows[s.enrolment]" v-model="rows[s.enrolment]!.how" class="input min-w-40" :aria-label="`What happens with ${s.name}`"><option v-for="(t, k) in HOW" :key="k" :value="k">{{ t }}</option></select></td>
        <td class="p-2" data-label="New class"><select v-if="rows[s.enrolment] && needs(rows[s.enrolment]!.how)" v-model="rows[s.enrolment]!.to" class="input min-w-32" :aria-label="`New class of ${s.name}`"><option value="">Choose one</option><option v-for="t in d.targets" :key="t.id" :value="t.id">{{ t.name }}{{ t.free === null ? '' : `, ${t.free} free` }}</option></select></td></tr></tbody>
    </table></div>
    <p v-if="form.problem.value" role="alert" class="mt-3 text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" class="mt-4" :loading="form.busy.value" :disabled="!deciding || !d.targets.length && Object.values(rows).some((r) => needs(r.how))">Move {{ many(deciding, 'student') }}</UButton>
  </form>
</template>

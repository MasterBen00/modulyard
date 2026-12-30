<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get } from '../../core/api'
import { formatDate, today } from '../../core/format'
import { newWith } from '../../core/records/types'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { KINDS, colour, many, plus, type Klass, type TodayLesson } from './kit'

/** What a teacher needs in the morning: own lessons, classes to mark, tests and homework. The office can look at everything. */
interface Exam { id: string; name: string; kind: string; date: string; time: string | null; course: string; courseName: string; marks: number; students: number; published: boolean }
interface Day {
  date: string; today: string; closed: string | null; byLesson: boolean; all: boolean; lessons: { today: TodayLesson; marked: boolean }[]; classes: Klass[]; exams: Exam[]
  homework: { id: string; name: string; dueOn: string; courseName: string; answers: number; online: boolean }[]; birthdays: { id: string; name: string; klass: string }[]; uncovered: number; applications: number
}
const route = useRoute()
const router = useRouter()
const date = computed(() => (/^\d{4}-\d{2}-\d{2}$/.test(String(route.query.date ?? '')) ? String(route.query.date) : today()))
const all = computed(() => route.query.all === '1')
const { data: d, error } = useQuery({ queryKey: computed(() => ['school', 'day', date.value, all.value]), queryFn: () => get<Day>(`/api/school/day?date=${date.value}&all=${all.value}`), refetchInterval: 60_000, placeholderData: (x) => x })
function go(day: string) { void router.replace({ query: { ...route.query, date: day === today() ? undefined : day } }) }
const register = (klass: string, period?: string) => ({ path: `/school/register/${klass}`, query: { date: date.value === today() ? undefined : date.value, period } })
const soon = computed(() => d.value?.exams.filter((e) => e.date >= date.value) ?? [])
const open = computed(() => d.value?.exams.filter((e) => e.date < date.value) ?? [])
const now = computed(() => new Intl.DateTimeFormat('en-GB', { hour: '2-digit', minute: '2-digit' }).format(new Date()))
</script>

<template>
  <PageHeader :title="date === today() ? 'School day' : formatDate(date)" :note="d?.closed ? `No school: ${d.closed}` : date === today() ? formatDate(date) : undefined">
    <div class="flex items-center gap-1" role="group" aria-label="Day">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="The day before" @click="go(plus(date, -1))" />
      <input :value="date" type="date" class="input w-auto" aria-label="Day" @change="go(($event.target as HTMLInputElement).value || today())">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="The next day" @click="go(plus(date, 1))" />
    </div>
    <label v-if="d?.all" class="flex items-center gap-2 text-sm"><input type="checkbox" :checked="all" @change="router.replace({ query: { ...route.query, all: all ? undefined : '1' } })">The whole school</label>
  </PageHeader>
  <p v-if="error && !d" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!d" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <div v-else class="space-y-6">
    <div v-if="d.uncovered || d.applications" class="flex flex-wrap gap-3 text-sm">
      <RouterLink v-if="d.uncovered" :to="{ path: '/school/cover', query: { date } }" class="panel flex items-center gap-2 px-4 py-3 hover:border-brand"><UIcon name="i-lucide-user-x" class="size-4 text-warning" />{{ many(d.uncovered, 'lesson') }} without a teacher</RouterLink>
      <RouterLink v-if="d.applications" to="/r/school.application" class="panel flex items-center gap-2 px-4 py-3 hover:border-brand"><UIcon name="i-lucide-inbox" class="size-4 text-brand" />{{ many(d.applications, 'new application') }}</RouterLink>
    </div>
    <div class="grid grid-cols-1 gap-6 lg:grid-cols-2">
      <section class="panel p-4 text-sm" aria-label="Lessons">
        <h2 class="font-semibold">{{ all ? 'All lessons' : 'Your lessons' }}</h2>
        <p v-if="!d.lessons.length" class="mt-2 text-quiet">{{ d.closed ? 'There is no school on this day.' : all ? 'The timetable is empty on this day.' : 'You have no lesson on this day.' }}</p>
        <ol v-else class="mt-3 space-y-2" :class="all && 'max-h-120 overflow-y-auto pr-1'">
          <li v-for="{ today: l, marked } in d.lessons" :key="l.lesson.slot" class="flex items-center gap-3 rounded-md border border-l-4 border-line p-2.5" :class="[colour(l.lesson.colour), date === today() && l.ends < now && 'opacity-60']">
            <span class="w-12 shrink-0 text-quiet tabular-nums">{{ l.starts }}<br>{{ l.ends }}</span>
            <span class="min-w-0 flex-1"><span class="block font-medium" :class="l.cancelled && 'line-through'">{{ l.lesson.subject }}, {{ l.lesson.className }}</span>
              <span class="block text-xs text-quiet">{{ [l.lesson.room, all ? (l.coverName ?? l.lesson.teacherName ?? 'Nobody yet') : null].filter(Boolean).join(', ') }}</span>
              <span v-if="l.cancelled" class="block text-xs text-warning">Does not happen</span><span v-else-if="l.cover" class="block text-xs text-warning">{{ l.coverName }} for {{ l.lesson.teacherName ?? 'nobody' }}</span><span v-else-if="l.away" class="block text-xs text-bad">{{ l.lesson.teacherName }} is away</span><span v-if="l.note" class="block text-xs">{{ l.note }}</span></span>
            <UButton v-if="!l.cancelled && date <= d.today" size="sm" :color="marked ? 'neutral' : 'primary'" :variant="marked ? 'ghost' : 'solid'" :icon="marked ? 'i-lucide-check' : undefined" :to="register(l.lesson.klass, d.byLesson ? l.lesson.period : undefined)" :aria-label="`Register of ${l.lesson.className}, ${l.starts}`">Register</UButton>
          </li>
        </ol>
      </section>
      <section class="panel p-4 text-sm" aria-label="Classes">
        <h2 class="font-semibold">{{ all ? 'All classes' : 'Your classes' }}</h2>
        <p v-if="!d.classes.length" class="mt-2 text-quiet">{{ d.all && !all ? 'You do not teach a class. Choose the whole school to see all of them.' : 'No classes yet.' }} <RouterLink v-if="can('school.class.create')" to="/r/school.class/new" class="link">Add a class</RouterLink></p>
        <ul v-else class="mt-2 divide-y divide-line">
          <li v-for="c in d.classes" :key="c.id" class="flex items-center gap-3 py-2">
            <span class="min-w-0 flex-1"><RouterLink :to="`/r/school.class/${c.id}`" class="link font-medium">{{ c.name }}</RouterLink><span class="block truncate text-xs text-quiet">{{ many(c.students, 'student') }}{{ c.teacher ? `, ${c.teacher}` : '' }}</span></span>
            <span class="text-right text-xs"><template v-if="c.marked"><span class="block" :class="c.missing > 0 ? 'text-warning' : 'text-success'">{{ c.missing ? `${c.missing} missing` : 'All here' }}</span><span v-if="c.late" class="block text-quiet">{{ c.late }} late</span></template><span v-else-if="!d.closed && c.students && date <= d.today" class="text-quiet">Not marked</span></span>
            <UButton v-if="!d.byLesson && c.students && !d.closed && date <= d.today" size="sm" color="neutral" variant="outline" :to="register(c.id)" :aria-label="`Register of ${c.name}`">Register</UButton>
          </li>
        </ul>
        <p v-if="d.birthdays.length" class="mt-3 flex items-start gap-2 border-t border-line pt-3"><UIcon name="i-lucide-cake" class="mt-0.5 size-4 shrink-0 text-brand" /><span>Birthday: <template v-for="(b, i) in d.birthdays" :key="b.id">{{ i ? ', ' : '' }}<RouterLink :to="`/r/school.student/${b.id}`" class="link">{{ b.name }}</RouterLink> ({{ b.klass }})</template></span></p>
      </section>
      <section class="panel p-4 text-sm" aria-label="Tests">
        <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Tests</h2><UButton v-if="can('school.exam.create')" size="sm" color="neutral" variant="outline" icon="i-lucide-plus" to="/r/school.exam/new">Add a test</UButton></div>
        <template v-if="open.length"><h3 class="mt-3 text-xs font-medium text-quiet">Marks not published yet</h3><ul class="divide-y divide-line"><li v-for="e in open" :key="e.id" class="flex items-center justify-between gap-3 py-2"><RouterLink :to="{ path: '/school/marks', query: { course: e.course } }" class="link min-w-0">{{ e.name }}<span class="block truncate text-xs text-quiet">{{ e.courseName }}, {{ formatDate(e.date) }}</span></RouterLink><span class="shrink-0 text-xs" :class="e.marks < e.students ? 'text-warning' : 'text-quiet'">{{ e.marks }} of {{ e.students }} marks</span></li></ul></template>
        <template v-if="soon.length"><h3 class="mt-3 text-xs font-medium text-quiet">In the next two weeks</h3><ul class="divide-y divide-line"><li v-for="e in soon" :key="e.id" class="flex items-center justify-between gap-3 py-2"><RouterLink :to="`/r/school.exam/${e.id}`" class="link min-w-0">{{ e.name }}<span class="block truncate text-xs text-quiet">{{ KINDS[e.kind] }}, {{ e.courseName }}</span></RouterLink><span class="shrink-0 text-xs text-quiet">{{ formatDate(e.date) }}{{ e.time ? ` at ${e.time}` : '' }}</span></li></ul></template>
        <p v-if="!d.exams.length" class="mt-2 text-quiet">No tests in the next two weeks, and every mark is published.</p>
      </section>
      <section class="panel p-4 text-sm" aria-label="Homework">
        <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Homework</h2><UButton v-if="can('school.homework.create')" size="sm" color="neutral" variant="outline" icon="i-lucide-plus" to="/r/school.homework/new">Give homework</UButton></div>
        <p v-if="!d.homework.length" class="mt-2 text-quiet">Nothing is due this week.</p>
        <ul v-else class="mt-2 divide-y divide-line"><li v-for="h in d.homework" :key="h.id" class="flex items-center justify-between gap-3 py-2"><RouterLink :to="`/r/school.homework/${h.id}`" class="link min-w-0">{{ h.name }}<span class="block truncate text-xs text-quiet">{{ h.courseName }}</span></RouterLink><span class="shrink-0 text-right text-xs text-quiet">{{ formatDate(h.dueOn) }}<span v-if="h.online" class="block">{{ many(h.answers, 'answer') }}</span></span></li></ul>
      </section>
    </div>
    <div class="flex flex-wrap gap-2 text-sm"><UButton v-if="can('school.behaviour.create')" color="neutral" variant="outline" icon="i-lucide-star" :to="newWith('school.behaviour', { kind: 'PRAISE' })">Praise a student</UButton><UButton v-if="can('school.absence.create')" color="neutral" variant="outline" icon="i-lucide-thermometer" to="/r/school.absence/new">A child is ill</UButton><UButton v-if="can('school.notice.create')" color="neutral" variant="outline" icon="i-lucide-megaphone" to="/r/school.notice/new">Write to families</UButton></div>
  </div>
</template>

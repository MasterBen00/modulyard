<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, remove } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import { newWith } from '../../core/records/types'
import { can, me } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt, toast } from '../../core/ui/toast'
import { colour, dayName, many, type Course, type Klass, type Lesson, type Period, type Year } from './kit'

/** The week of a class or a teacher. Choose a subject on the left and a place in the week, or drag it there. */
interface Table { days: string[]; periods: Period[]; lessons: Lesson[]; courses: Course[]; canEdit: boolean }
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const { data: years } = useQuery({ queryKey: ['school', 'years'], queryFn: () => get<Year[]>('/api/school/years'), staleTime: 60_000 })
const year = computed(() => years.value?.find((y) => y.id === route.query.year) ?? years.value?.find((y) => y.now) ?? years.value?.[0])
const { data: classes } = useQuery({ queryKey: computed(() => ['school', 'classes', year.value?.id]), queryFn: () => get<Klass[]>(`/api/school/classes?year=${year.value!.id}`), enabled: computed(() => !!year.value) })
const teacher = computed(() => (route.query.teacher ? String(route.query.teacher) : ''))
const klass = computed(() => (teacher.value ? '' : String(route.query.klass ?? (classes.value?.find((c) => c.mine) ?? classes.value?.[0])?.id ?? '')))
const { data: d, error } = useQuery({
  queryKey: computed(() => ['school', 'timetable', klass.value, teacher.value, year.value?.id]), enabled: computed(() => !!klass.value || (!!teacher.value && !!year.value)), placeholderData: (x) => x,
  queryFn: () => get<Table>(teacher.value ? `/api/school/timetable?teacher=${teacher.value}&year=${year.value!.id}` : `/api/school/timetable?klass=${klass.value}`),
})
const edit = computed(() => !!d.value?.canEdit && !teacher.value)
const at = (day: string, period: string) => d.value!.lessons.filter((l) => l.day === day && l.period === period)
const go = (query: Record<string, string | undefined>) => void router.replace({ query: { ...route.query, ...query } })
const refresh = () => client.invalidateQueries({ queryKey: ['school'] })

const held = ref<{ course: string; slot?: string; name: string } | null>(null)
async function put(day: string, period: string) {
  const h = held.value
  if (!h || !edit.value) return
  held.value = null
  if (await attempt(() => post('/api/school/lessons', { course: h.course, day, period, moved: h.slot ?? null }))) {
    // The same subject stays in the hand until all its lessons have a place.
    const c = d.value!.courses.find((x) => x.id === h.course)
    if (!h.slot && c && c.placed + 1 < c.lessons) held.value = h
    await refresh()
  }
}
async function take(l: Lesson) { held.value = null; if (await attempt(() => remove(`/api/school/lessons/${l.slot}`))) await refresh() }
const busy = ref(false)
async function fill(whole: boolean) {
  held.value = null
  busy.value = true
  await attempt(async () => { const r = await post<{ placed: number; left: string[] }>('/api/school/timetable/fill', { year: year.value!.id, klass: whole ? null : klass.value }); left.value = r.left; toast(r.placed ? `${many(r.placed, 'lesson')} placed` : 'There was nothing to place') })
  busy.value = false
  await refresh()
}
const left = ref<string[]>([])
const clearing = ref(false)
async function clear() { if (await attempt(() => post('/api/school/timetable/clear', { klass: klass.value }), 'The timetable is empty')) { clearing.value = false; await refresh() } }
const picked = ref<string | null>(null)
const print = () => window.print()
</script>

<template>
  <PageHeader title="Timetable" :note="year?.name">
    <select v-if="years && years.length > 1" :value="year?.id" class="input w-auto print:hidden" aria-label="School year" @change="go({ year: ($event.target as HTMLSelectElement).value, klass: undefined })"><option v-for="y in years" :key="y.id" :value="y.id">{{ y.name }}</option></select>
    <select v-if="classes?.length" :value="klass" class="input w-auto print:hidden" aria-label="Class" @change="go({ klass: ($event.target as HTMLSelectElement).value, teacher: undefined })"><option v-if="teacher" value="">Choose a class</option><option v-for="c in classes" :key="c.id" :value="c.id">{{ c.name }}</option></select>
    <div v-if="can('platform.member.view') || can('school.timetable.manage')" class="w-44 print:hidden"><LinkInput v-model="picked" link-to="platform.member" placeholder="A teacher" name="teacher" @picked="$event && go({ teacher: $event.id, klass: undefined })" /></div>
    <UButton class="print:hidden" color="neutral" variant="outline" @click="go({ teacher: me?.userId, klass: undefined })">My lessons</UButton>
    <UButton class="print:hidden" color="neutral" variant="outline" icon="i-lucide-printer" aria-label="Print" @click="print" />
  </PageHeader>
  <p v-if="error && !d" role="alert" class="text-bad">{{ error.message }}</p>
  <p v-else-if="classes && !classes.length && !teacher" class="panel p-6 text-sm">There are no classes in this year yet. <RouterLink v-if="can('school.class.create')" to="/r/school.class/new" class="link">Add a class</RouterLink></p>
  <p v-else-if="years && !years.length" class="panel p-6 text-sm">Add a school year first. <RouterLink v-if="can('school.year.create')" to="/r/school.year/new" class="link">Add one</RouterLink></p>
  <USkeleton v-else-if="!d" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <p v-else-if="!d.periods.length" class="panel p-6 text-sm">When do lessons begin and end? <RouterLink to="/r/school.period" class="link">Add the lesson times</RouterLink></p>
  <div v-else class="grid grid-cols-1 gap-6" :class="edit && 'xl:grid-cols-[18rem_1fr]'">
    <aside v-if="edit" class="panel self-start p-4 text-sm print:hidden" aria-label="Subjects of the class">
      <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Subjects</h2><UButton v-if="can('school.course.create')" size="sm" color="neutral" variant="outline" icon="i-lucide-plus" :to="newWith('school.course', { classId: klass }, { classId: classes?.find((c) => c.id === klass)?.name ?? '' })">Add</UButton></div>
      <p v-if="!d.courses.length" class="mt-2 text-quiet">Which subjects does this class have? Add the first one.</p>
      <p v-else class="mt-1 text-xs text-quiet">Choose a subject, then a place in the week.</p>
      <ul class="mt-3 space-y-2"><li v-for="c in d.courses" :key="c.id">
        <button type="button" draggable="true" class="w-full rounded-md border border-l-4 border-line p-2 text-left" :class="[colour(c.colour), held?.course === c.id && 'outline-2 outline-brand']" :aria-pressed="held?.course === c.id" @click="held = held?.course === c.id ? null : { course: c.id, name: c.subject }" @dragstart="held = { course: c.id, name: c.subject }"><span class="flex justify-between gap-2 font-medium">{{ c.subject }}<span :class="c.placed < c.lessons ? 'text-warning' : 'text-success'">{{ c.placed }} of {{ c.lessons }}</span></span><span class="block text-xs text-quiet">{{ c.teacherName ?? 'No teacher yet' }}</span></button>
        <RouterLink :to="`/r/school.course/${c.id}`" class="link inline-block py-1 text-xs">Change</RouterLink></li></ul>
      <div class="mt-4 space-y-2 border-t border-line pt-4"><UButton block icon="i-lucide-wand-sparkles" :loading="busy" @click="fill(false)">Fill in the rest</UButton><UButton block color="neutral" variant="outline" :loading="busy" @click="fill(true)">Fill every class</UButton><UButton v-if="d.lessons.length" block color="neutral" variant="ghost" @click="clearing = true">Empty this timetable</UButton><UButton v-if="can('school.not_free.view')" block color="neutral" variant="ghost" to="/r/school.not_free">Times teachers cannot come</UButton></div>
      <div v-if="left.length" class="mt-3 rounded-md bg-warning/10 p-3" role="status"><p class="font-medium">No place left for</p><ul class="mt-1 text-xs"><li v-for="l in left" :key="l">{{ l }}</li></ul><p class="mt-1 text-xs text-quiet">Another teacher or another room may help.</p></div>
    </aside>
    <div class="min-w-0">
      <p v-if="held" class="mb-2 text-sm" role="status">Where does {{ held.name }} go? <button type="button" class="link" @click="held = null">Stop</button></p>
      <div class="panel overflow-x-auto"><table class="w-full min-w-200 table-fixed text-sm">
        <caption class="sr-only">Lessons of the week</caption>
        <thead><tr class="border-b border-line"><th scope="col" class="w-20 p-2 text-left font-medium">Time</th><th v-for="x in d.days" :key="x" scope="col" class="p-2 text-left font-medium">{{ dayName(x) }}</th></tr></thead>
        <tbody><tr v-for="p in d.periods" :key="p.id" class="border-b border-line align-top last:border-0" :class="!p.lesson && 'bg-canvas text-xs text-quiet'">
          <th scope="row" class="p-2 text-left text-xs font-normal text-quiet tabular-nums"><span class="font-medium text-ink">{{ p.name }}</span><br>{{ p.starts }}<br>{{ p.ends }}</th>
          <td v-if="!p.lesson" :colspan="d.days.length" />
          <template v-else><td v-for="x in d.days" :key="x" class="h-16 p-1" @dragover.prevent @drop.prevent="put(x, p.id)">
            <div v-for="l in at(x, p.id)" :key="l.slot" class="group relative mb-1 rounded-md border-l-4 p-1.5 last:mb-0" :class="colour(l.colour)" :draggable="edit" @dragstart="held = { course: l.course, slot: l.slot, name: l.subject }">
              <span class="block truncate font-medium" :title="l.subject">{{ l.subject }}</span><span class="block truncate text-xs text-quiet">{{ teacher ? l.className : (l.teacherName ?? 'Nobody yet') }}</span><span v-if="l.room" class="block truncate text-xs text-quiet">{{ l.room }}</span>
              <button v-if="edit" type="button" class="absolute top-0.5 right-0.5 rounded p-0.5 text-quiet opacity-0 group-hover:opacity-100 pointer-coarse:p-1.5 pointer-coarse:opacity-100 hover:text-bad focus:opacity-100 print:hidden" :aria-label="`Take ${l.subject} off ${dayName(x)}, lesson ${p.name}`" @click="take(l)"><UIcon name="i-lucide-x" class="size-3.5" /></button>
            </div>
            <button v-if="edit && held && (!at(x, p.id).length || at(x, p.id).every((l) => l.split))" type="button" class="flex h-full min-h-12 w-full items-center justify-center rounded-md border border-dashed border-brand text-brand hover:bg-brand/10" :aria-label="`Put ${held.name} on ${dayName(x)}, lesson ${p.name}`" @click="put(x, p.id)"><UIcon name="i-lucide-plus" class="size-4" /></button>
          </td></template>
        </tr></tbody>
      </table></div>
    </div>
  </div>
  <ModalDialog v-if="clearing" title="Empty this timetable?" @close="clearing = false"><p class="text-sm">Every lesson of this class loses its place in the week. The subjects stay.</p><div class="mt-4 flex justify-end gap-2"><UButton color="neutral" variant="outline" @click="clearing = false">Cancel</UButton><UButton color="error" @click="clear">Empty it</UButton></div></ModalDialog>
</template>

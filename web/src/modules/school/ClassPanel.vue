<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post } from '../../core/api'
import { today } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can, me } from '../../core/session'
import { attempt, toast } from '../../core/ui/toast'
import { many, termOf, type Year } from './kit'

const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
interface Pupil { enrolment: string; student: string; name: string; roll: number | null; state: string | null }
const idOf = (x: unknown) => (x && typeof x === 'object' ? String((x as { id: string }).id) : x ? String(x) : '')
const { data: r } = useQuery({ queryKey: computed(() => ['side', 'class', props.record.id]), queryFn: () => get<{ pupils: Pupil[]; byLesson: boolean }>(`/api/school/register?klass=${props.record.id}&date=${today()}`), enabled: can('school.student.view') })
const { data: years } = useQuery({ queryKey: ['school', 'years'], queryFn: () => get<Year[]>('/api/school/years') })
const year = computed(() => years.value?.find((y) => y.id === idOf(props.record.values.yearId)))
const term = ref('')
watch(year, (y) => { if (y && !term.value) term.value = termOf(y.terms, today())?.id ?? 'year' }, { immediate: true })
const cards = computed(() => can('school.report_card.edit') && (can('school.teach.all') || idOf(props.record.values.teacherId) === me.value?.userId))
const body = () => ({ klass: props.record.id, term: term.value === 'year' ? null : term.value })
const refresh = () => client.invalidateQueries({ queryKey: ['list'] })
const make = async () => { if (await attempt(async () => { const n = await post<{ made: number; kept: number }>('/api/school/cards', body()); toast(`${many(n.made, 'report card')} ready to check${n.kept ? `, ${n.kept} were published before` : ''}`) })) await refresh() }
const publish = async () => { if (window.confirm('Publish every report card of this class? Families get an email.') && (await attempt(async () => { const n = await post<{ count: number }>('/api/school/cards/publish', body()); toast(`${many(n.count, 'report card')} published`) }))) await refresh() }
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Students">
    <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">{{ r ? many(r.pupils.length, 'student') : 'Students' }}</h2><UButton v-if="can('school.enrolment.create')" size="sm" color="neutral" variant="outline" icon="i-lucide-plus" :to="newWith('school.enrolment', { classId: record.id }, { classId: String(record.values.name) })">Add</UButton></div>
    <ol v-if="r?.pupils.length" class="mt-2 max-h-80 divide-y divide-line overflow-y-auto"><li v-for="p in r.pupils" :key="p.enrolment" class="flex gap-2 py-1.5"><span class="w-6 shrink-0 text-right text-quiet tabular-nums">{{ p.roll }}</span><RouterLink :to="`/r/school.student/${p.student}`" class="link min-w-0 flex-1 truncate">{{ p.name }}</RouterLink></li></ol>
    <p v-else-if="r" class="mt-2 text-quiet">{{ r.byLesson ? 'No lesson today, so the register is empty. Students are in the list Years of students.' : 'Nobody yet.' }}</p>
    <div class="mt-3 flex flex-wrap gap-2 border-t border-line pt-3"><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-clipboard-check" :to="`/school/register/${record.id}`">Register</UButton><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-calendar-days" :to="{ path: '/school/timetable', query: { klass: record.id } }">Timetable</UButton><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-pencil-line" :to="{ path: '/school/marks', query: { klass: record.id } }">Marks</UButton><UButton v-if="can('school.notice.create')" size="sm" color="neutral" variant="outline" icon="i-lucide-megaphone" :to="newWith('school.notice', { classId: record.id }, { classId: String(record.values.name) })">Write to families</UButton></div>
  </section>
  <section v-if="cards && year" class="panel p-4 text-sm" aria-label="Report cards">
    <h2 class="font-semibold">Report cards</h2>
    <p class="mt-1 text-quiet">Made from the marks and the register. Check them, write a remark, then publish them.</p>
    <select v-model="term" class="input mt-3" aria-label="For which time"><option v-for="t in year.terms" :key="t.id" :value="t.id">{{ t.name }}</option><option value="year">The whole year</option></select>
    <div class="mt-3 flex flex-wrap gap-2"><UButton size="sm" @click="make">Make or update</UButton><UButton size="sm" color="neutral" variant="outline" @click="publish">Publish all</UButton><RouterLink to="/r/school.report_card" class="link self-center text-xs">See them</RouterLink></div>
  </section>
</template>

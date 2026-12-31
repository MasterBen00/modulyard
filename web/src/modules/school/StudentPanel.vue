<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatNumber, today } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import RunningBill from '../accounting/RunningBill.vue'
import { STATES, many } from './kit'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface About {
  enrolment: string | null; klass: string | null; className: string | null; yearName: string | null; roll: number | null; family: { contact: string; name: string; relation: string; phone: string | null; email: string | null; collects: boolean }[]; siblings: { id: string; name: string; klass: string | null }[]
  subjects: { course: string; name: string; percent: string; grade: string | null }[]; average: string | null; days: number; absent: number; excused: number; late: number; missed: { date: string; state: string; note: string | null; minutes: number | null }[]; points: number
}
const RELATION: Record<string, string> = { MOTHER: 'Mother', FATHER: 'Father', GRANDPARENT: 'Grandparent', GUARDIAN: 'Guardian', OTHER: '' }
const client = useQueryClient()
const { data: a } = useQuery({ queryKey: computed(() => ['side', 'student', props.record.id]), queryFn: () => get<About>(`/api/school/students/${props.record.id}`) })
const active = computed(() => props.record.values.state === 'ACTIVE' && !props.record.archived)
const here = computed(() => (a.value?.days ? Math.round(((a.value.days - a.value.absent - a.value.excused) / a.value.days) * 1000) / 10 : null))
const name = computed(() => String(props.record.values.name))
const refresh = () => Promise.all(['record', 'list', 'side', 'school'].map((k) => client.invalidateQueries({ queryKey: [k] })))

const leaving = ref(false)
const on = ref(today())
const why = ref('')
const finished = ref(false)
const form = useForm()
async function leave() { if (await form.submit(() => post(`/api/school/students/${props.record.id}/leave`, { on: on.value || null, why: why.value.trim() || null, finished: finished.value }))) { leaving.value = false; toast('Saved'); await refresh() } }
const page = ref('')
const show = () => attempt(async () => { page.value = (await get<{ address: string }>(`/api/school/students/${props.record.id}/page`)).address })
const renew = () => attempt(async () => { page.value = (await post<{ address: string }>(`/api/school/students/${props.record.id}/new-page`)).address }, 'The old addresses do not work any more')
const copy = () => attempt(() => navigator.clipboard.writeText(page.value), 'Copied')
</script>

<template>
  <section v-if="a" class="panel p-4 text-sm" aria-label="This year">
    <div class="flex items-start justify-between gap-2"><h2 class="font-semibold">{{ a.className ? `Class ${a.className}` : 'No class yet' }}</h2><RouterLink v-if="a.enrolment" :to="`/r/school.enrolment/${a.enrolment}`" class="link text-xs">{{ a.yearName }}</RouterLink></div>
    <UButton v-if="!a.enrolment && active && can('school.enrolment.create')" class="mt-2" size="sm" :to="newWith('school.enrolment', { studentId: record.id }, { studentId: name })">Choose a class</UButton>
    <dl v-if="a.enrolment" class="mt-3 grid grid-cols-3 gap-2 text-center"><div class="rounded-md bg-canvas p-2"><dt class="text-xs text-quiet">At school</dt><dd class="text-lg font-semibold">{{ here === null ? '–' : `${formatNumber(here)}%` }}</dd></div><div class="rounded-md bg-canvas p-2"><dt class="text-xs text-quiet">Average</dt><dd class="text-lg font-semibold">{{ a.average === null ? '–' : `${formatNumber(a.average, 0)}%` }}</dd></div><div class="rounded-md bg-canvas p-2"><dt class="text-xs text-quiet">Points</dt><dd class="text-lg font-semibold">{{ a.points }}</dd></div></dl>
    <ul v-if="a.subjects.length" class="mt-3 space-y-2" aria-label="Marks by subject"><li v-for="s in a.subjects" :key="s.course"><div class="flex justify-between gap-2"><RouterLink :to="{ path: '/school/marks', query: { course: s.course, term: 'all' } }" class="hover:underline">{{ s.name }}</RouterLink><span class="tabular-nums">{{ s.grade ? `${s.grade}, ` : '' }}{{ formatNumber(s.percent, 0) }}%</span></div><div class="mt-0.5 h-1.5 overflow-hidden rounded-full bg-line" aria-hidden="true"><div class="h-full rounded-full bg-brand" :style="{ width: `${Math.min(100, Number(s.percent))}%` }" /></div></li></ul>
    <details v-if="a.missed.length" class="mt-3"><summary class="cursor-pointer">{{ many(a.absent + a.excused, 'day') }} missed, {{ a.late }} times late</summary><ul class="mt-2 space-y-1 text-xs"><li v-for="(m, i) in a.missed" :key="i" class="flex justify-between gap-2"><span>{{ formatDate(m.date) }}</span><span :class="m.state === 'ABSENT' ? 'text-bad' : 'text-quiet'">{{ STATES[m.state] }}{{ m.minutes ? `, ${m.minutes} min` : '' }}{{ m.note ? `, ${m.note}` : '' }}</span></li></ul></details>
  </section>
  <section v-if="a" class="panel p-4 text-sm" aria-label="Family">
    <h2 class="font-semibold">Family</h2>
    <p v-if="!a.family.length" class="mt-1 text-warning">Nobody is here yet. Add the family on this student.</p>
    <ul class="mt-2 space-y-2"><li v-for="f in a.family" :key="f.contact"><RouterLink :to="`/r/contacts.contact/${f.contact}`" class="link font-medium">{{ f.name }}</RouterLink><span class="text-quiet">{{ RELATION[f.relation] ? `, ${RELATION[f.relation]}` : '' }}</span><a v-if="f.phone" :href="`tel:${f.phone}`" class="link block py-0.5">{{ f.phone }}</a><a v-if="f.email" :href="`mailto:${f.email}`" class="link block truncate py-0.5">{{ f.email }}</a><span v-if="!f.collects" class="flex items-center gap-1 text-bad"><UIcon name="i-lucide-shield-alert" class="size-4" />May not collect the child</span></li></ul>
    <p v-if="a.siblings.length" class="mt-3 border-t border-line pt-3">Brothers and sisters: <template v-for="(s, i) in a.siblings" :key="s.id">{{ i ? ', ' : '' }}<RouterLink :to="`/r/school.student/${s.id}`" class="link">{{ s.name }}</RouterLink>{{ s.klass ? ` (${s.klass})` : '' }}</template></p>
  </section>
  <RunningBill v-if="a?.enrolment && record.values.state" type="school.enrolment" :id="a.enrolment" title="Bill of this year" empty="Fees appear here once they are charged." />
  <section v-if="active" class="panel p-4 text-sm" aria-label="More">
    <h2 class="font-semibold">More</h2>
    <div class="mt-3 flex flex-wrap gap-2">
      <UButton v-if="can('school.behaviour.create')" size="sm" color="neutral" variant="outline" icon="i-lucide-star" :to="newWith('school.behaviour', { studentId: record.id }, { studentId: name })">Behaviour</UButton>
      <UButton v-if="can('school.absence.create')" size="sm" color="neutral" variant="outline" icon="i-lucide-thermometer" :to="newWith('school.absence', { studentId: record.id }, { studentId: name })">Absence</UButton>
      <UButton v-if="can('school.letter.create')" size="sm" color="neutral" variant="outline" icon="i-lucide-scroll-text" :to="newWith('school.letter', { studentId: record.id }, { studentId: name })">Letter</UButton>
      <template v-if="can('school.student.edit')"><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-link" @click="show">Page of the student</UButton><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-log-out" @click="leaving = true">Leaves the school</UButton></template>
    </div>
  </section>
  <ModalDialog v-if="page" title="Page of the student" @close="page = ''"><div class="space-y-3 text-sm"><p>Here {{ name }} sees the timetable, homework and marks, and hands in homework. It shows no bills. The family gets its own page with Send the family its page.</p><p class="rounded-md bg-canvas p-3 break-all">{{ page }}</p><div class="flex flex-wrap gap-2"><UButton icon="i-lucide-copy" @click="copy">Copy</UButton><UButton color="neutral" variant="outline" @click="renew">Make new addresses</UButton></div><p class="text-quiet">New addresses are for when somebody else got the old one. The pages of the parents change too.</p></div></ModalDialog>
  <ModalDialog v-if="leaving" :title="`${name} leaves the school`" @close="leaving = false">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="leave"><TextField v-model="on" label="Last day" type="date" :error="form.fields.value.on" /><TextField v-model="why" label="Why" maxlength="500" /><label class="flex gap-2"><input v-model="finished" type="checkbox">Finished our school</label><p class="text-quiet">Marks and bills stay. Monthly fees stop after the last day.</p>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end gap-2"><UButton type="button" color="neutral" variant="outline" @click="leaving = false">Cancel</UButton><UButton type="submit" :loading="form.busy.value">Save</UButton></div></form>
  </ModalDialog>
</template>

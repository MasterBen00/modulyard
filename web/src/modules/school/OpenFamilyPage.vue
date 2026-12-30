<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { DAYS, REASONS, STATES, colour, dayName, many, weekday } from './kit'

/** Everything a family needs from the school, behind its own address. A student has a page like this without bills and notes. */
interface Lesson { day: string; starts: string; ends: string; subject: string; teacher: string | null; room: string | null; colour: string | null }
interface Work { id: string; name: string; subject: string; text: string | null; dueOn: string; file: boolean; online: boolean; answer: string | null; state: string | null; comment: string | null }
interface Notice { id: string; name: string; text: string; date: string; file: boolean; question: string | null; answerBy: string | null; yes: boolean | null; said: string | null; open: boolean }
interface Card { id: string; term: string; subjects: { subject: string; percent: string | null; grade: string | null; teacher: string | null; remark: string | null }[]; average: string | null; grade: string | null; passed: boolean | null; place: number | null; outOf: number | null; absent: number; late: number; remark: string | null }
interface Child {
  id: string; enrolment: string | null; name: string; klass: string | null; teacher: string | null; year: string | null; lessons: Lesson[]; changes: { date: string; starts: string; subject: string; cancelled: boolean; teacher: string | null; room: string | null; note: string | null }[]; homework: Work[]
  exams: { name: string; subject: string; date: string; time: string | null; room: string | null; about: string | null }[]; marks: { name: string; subject: string; date: string; points: string | null; most: string; missed: boolean; remark: string | null }[]; subjects: { name: string; percent: string; grade: string | null }[]; average: string | null; cards: Card[]
  missed: { date: string; state: string; minutes: number | null }[]; notes: { firstDay: string; lastDay: string; reason: string; state: string }[]; behaviour: { date: string; kind: string; name: string; text: string | null; points: number }[]; notices: Notice[]; bills: { enrolment: string; year: string; lines: { text: string; on: string; amount: string }[]; charged: string; paid: string; left: string | null; now: string | null }[]
}
interface Family { company: string; name: string; parent: boolean; today: string; days: string[]; holidays: { name: string; firstDay: string; lastDay: string }[]; children: Child[] }
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const path = `/api/open/school/${route.params.company as string}/family/${route.params.key as string}`
const { data: f, error } = useQuery({ queryKey: ['open-family', path], queryFn: () => get<Family>(path), retry: false })
const child = computed(() => f.value?.children.find((c) => c.id === route.query.child) ?? f.value?.children[0])
const go = (query: Record<string, string>) => void router.replace({ query: { ...route.query, ...query } })
const TABS = computed(() => [['home', 'Now'], ['week', 'Timetable'], ['marks', 'Marks'], ...(f.value?.parent && child.value?.bills.length ? [['bill', 'Bill']] : [])] as [string, string][])
const tab = computed(() => TABS.value.find(([k]) => k === route.query.tab)?.[0] ?? 'home')
const refresh = () => client.invalidateQueries({ queryKey: ['open-family'] })
const day = ref('')
const shownDay = computed(() => day.value || (f.value ? (f.value.days.includes(weekday(f.value.today)) ? weekday(f.value.today) : f.value.days[0]!) : 'MONDAY'))
const lessons = computed(() => child.value?.lessons.filter((l) => l.day === shownDay.value) ?? [])
const waiting = computed(() => child.value?.notices.filter((n) => n.open && n.yes === null) ?? [])
const range = (a: string, b: string) => (a === b ? formatDate(a) : `${formatDate(a)} to ${formatDate(b)}`)

const absent = reactive({ firstDay: '', lastDay: '', reason: 'ILL', text: '' })
const telling = ref(false)
const tell = useForm()
async function report() { if (await tell.submit(() => post(`${path}/absent`, { student: child.value!.id, firstDay: absent.firstDay || null, lastDay: absent.lastDay || null, reason: absent.reason, text: absent.text }))) { telling.value = false; Object.assign(absent, { firstDay: '', lastDay: '', text: '' }); await refresh() } }
const say = ref<Record<string, string>>({})
const act = useForm()
const answer = async (n: Notice, yes: boolean) => { if (await act.submit(() => post(`${path}/answer`, { student: child.value!.id, notice: n.id, yes, text: say.value[n.id] ?? '' }))) await refresh() }
const writing = ref('')
const text = ref('')
const hand = useForm()
function write(w: Work) { writing.value = w.id; text.value = w.answer ?? ''; hand.problem.value = '' }
async function send(w: Work) { if (await hand.submit(() => post(`${path}/homework`, { student: child.value!.id, homework: w.id, text: text.value }))) { writing.value = ''; await refresh() } }
const pay = (enrolment: string) => act.submit(async () => { location.assign((await post<{ address: string }>(`${path}/pay`, { enrolment })).address) })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-3xl space-y-5 px-4 py-8 text-sm sm:py-12">
    <div v-if="error && !f" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this page</h1><p class="mt-2 text-quiet">Open the link in the newest email of the school again, or ask the school for a new one.</p></div>
    <USkeleton v-else-if="!f" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <p v-else-if="!child" class="panel p-6">There is no student on this page any more.</p>
    <template v-else>
      <header class="flex flex-wrap items-end justify-between gap-3"><div><p class="text-quiet">{{ f.company }}</p><h1 class="text-2xl font-semibold tracking-tight">{{ child.name }}</h1><p v-if="child.klass" class="mt-1 text-quiet">Class {{ child.klass }}{{ child.teacher ? `, ${child.teacher}` : '' }}, {{ child.year }}</p></div>
        <div v-if="f.children.length > 1" class="flex gap-1" role="group" aria-label="Your children"><button v-for="c in f.children" :key="c.id" type="button" class="rounded-md border px-3 py-1.5" :class="c.id === child.id ? 'border-brand bg-brand/10 font-medium' : 'border-line'" :aria-pressed="c.id === child.id" @click="go({ child: c.id })">{{ c.name.split(' ')[0] }}</button></div></header>
      <nav class="flex gap-1 border-b border-line print:hidden" aria-label="Parts of this page"><button v-for="[k, t] in TABS" :key="k" type="button" class="-mb-px border-b-2 px-3 py-2" :class="tab === k ? 'border-brand font-medium' : 'border-transparent text-quiet hover:text-ink'" :aria-current="tab === k ? 'page' : undefined" @click="go({ tab: k })">{{ t }}</button></nav>
      <p v-if="act.problem.value" role="alert" class="text-bad">{{ act.problem.value }}</p>

      <template v-if="tab === 'home'">
        <section v-for="n in waiting" :key="n.id" class="panel border-l-4 border-l-brand p-5" :aria-label="n.name"><h2 class="text-base font-semibold">{{ n.name }}</h2><p class="mt-1 break-words whitespace-pre-line">{{ n.text }}</p><a v-if="n.file" :href="`${path}/file/notice/${n.id}`" class="link mt-2 inline-flex items-center gap-1"><UIcon name="i-lucide-paperclip" class="size-4" />Open the file</a>
          <p class="mt-3 font-medium">{{ n.question }}</p><p v-if="n.answerBy" class="text-quiet">Please answer until {{ formatDate(n.answerBy) }}.</p>
          <template v-if="f.parent"><input v-model="say[n.id]" class="input mt-2" maxlength="1000" placeholder="A word about it, if you like" :aria-label="`A word about ${n.name}`"><div class="mt-3 flex gap-2"><UButton :loading="act.busy.value" @click="answer(n, true)">Yes</UButton><UButton color="neutral" variant="outline" :loading="act.busy.value" @click="answer(n, false)">No</UButton></div></template><p v-else class="mt-2 text-quiet">Your parents answer this on their own page.</p></section>
        <section v-if="child.changes.length" class="panel p-5" aria-label="Changes this week"><h2 class="text-base font-semibold">Changes this week</h2><ul class="mt-2 space-y-1.5"><li v-for="(c, i) in child.changes" :key="i"><span class="font-medium">{{ formatDate(c.date) }}, {{ c.starts }}, {{ c.subject }}:</span> {{ c.cancelled ? 'does not happen' : [c.teacher ? `with ${c.teacher}` : '', c.room ? `in ${c.room}` : ''].filter(Boolean).join(', ') || 'see the note' }}{{ c.note ? `. ${c.note}` : '' }}</li></ul></section>
        <section class="panel p-5" aria-label="Homework"><h2 class="text-base font-semibold">Homework</h2><p v-if="!child.homework.length" class="mt-2 text-quiet">Nothing to do.</p>
          <ul class="mt-2 divide-y divide-line"><li v-for="w in child.homework" :key="w.id" class="py-3"><div class="flex items-start justify-between gap-3"><div class="min-w-0"><p class="font-medium">{{ w.name }}</p><p class="text-quiet">{{ w.subject }}</p></div><span class="shrink-0" :class="w.state === 'GOOD' || w.state === 'IN' ? 'text-success' : w.dueOn < f.today ? 'text-bad' : 'text-quiet'">{{ w.state === 'GOOD' ? 'Good' : w.state === 'IN' ? 'Handed in' : w.state === 'AGAIN' ? 'Do it again' : `Until ${formatDate(w.dueOn)}` }}</span></div>
            <p v-if="w.text" class="mt-1 break-words whitespace-pre-line">{{ w.text }}</p><p v-if="w.comment" class="mt-1 rounded-md bg-canvas p-2">Teacher: {{ w.comment }}</p>
            <div class="mt-2 flex flex-wrap gap-3"><a v-if="w.file" :href="`${path}/file/homework/${w.id}`" class="link inline-flex items-center gap-1"><UIcon name="i-lucide-paperclip" class="size-4" />Open the file</a><button v-if="w.online && w.state !== 'GOOD' && writing !== w.id" type="button" class="link" @click="write(w)">{{ w.answer ? 'Change the answer' : 'Write the answer' }}</button></div>
            <form v-if="writing === w.id" class="mt-2 space-y-2" novalidate @submit.prevent="send(w)"><textarea v-model="text" class="input min-h-32" maxlength="20000" :aria-label="`Answer to ${w.name}`" /><p v-if="hand.problem.value" role="alert" class="text-bad">{{ hand.problem.value }}</p><div class="flex gap-2"><UButton type="submit" size="sm" :loading="hand.busy.value">Hand in</UButton><UButton type="button" size="sm" color="neutral" variant="outline" @click="writing = ''">Cancel</UButton></div></form></li></ul></section>
        <section v-if="child.exams.length" class="panel p-5" aria-label="Tests to come"><h2 class="text-base font-semibold">Tests to come</h2><ul class="mt-2 divide-y divide-line"><li v-for="(e, i) in child.exams" :key="i" class="flex justify-between gap-3 py-2"><span><span class="font-medium">{{ e.subject }}</span>, {{ e.name }}<span v-if="e.about" class="block text-quiet">{{ e.about }}</span></span><span class="shrink-0 text-right text-quiet">{{ formatDate(e.date) }}<span v-if="e.time || e.room" class="block">{{ [e.time, e.room].filter(Boolean).join(', ') }}</span></span></li></ul></section>
        <section v-if="f.parent && child.enrolment" class="panel p-5" aria-label="Absence"><div class="flex flex-wrap items-center justify-between gap-2"><h2 class="text-base font-semibold">Absence</h2><UButton v-if="!telling" size="sm" color="neutral" variant="outline" icon="i-lucide-thermometer" @click="telling = true; absent.firstDay = f.today">My child cannot come</UButton></div>
          <form v-if="telling" class="mt-3 space-y-4" novalidate @submit.prevent="report"><div class="grid grid-cols-1 gap-4 sm:grid-cols-3"><TextField v-model="absent.firstDay" label="First day" type="date" :error="tell.fields.value.firstDay" /><TextField v-model="absent.lastDay" label="Last day" type="date" help="Empty for one day." :error="tell.fields.value.lastDay" /><FormField v-slot="x" label="Reason" :error="tell.fields.value.reason"><select :id="x.id" v-model="absent.reason" class="input"><option v-for="(t, k) in REASONS" :key="k" :value="k">{{ t }}</option></select></FormField></div><TextField v-model="absent.text" label="More about it" maxlength="2000" /><p v-if="tell.problem.value && !Object.keys(tell.fields.value).length" role="alert" class="text-bad">{{ tell.problem.value }}</p><div class="flex gap-2"><UButton type="submit" :loading="tell.busy.value">Tell the school</UButton><UButton type="button" color="neutral" variant="outline" @click="telling = false">Cancel</UButton></div></form>
          <ul v-if="child.notes.length" class="mt-3 space-y-1"><li v-for="(n, i) in child.notes" :key="i" class="flex justify-between gap-3"><span>{{ range(n.firstDay, n.lastDay) }}, {{ REASONS[n.reason]?.toLowerCase() }}</span><span :class="n.state === 'FINE' ? 'text-success' : n.state === 'REFUSED' ? 'text-bad' : 'text-quiet'">{{ n.state === 'FINE' ? 'Excused' : n.state === 'REFUSED' ? 'Not excused' : 'The school has it' }}</span></li></ul>
          <details v-if="child.missed.length" class="mt-3"><summary class="cursor-pointer">Missed or late {{ many(child.missed.length, 'time') }} this year</summary><ul class="mt-2 space-y-1"><li v-for="(m, i) in child.missed" :key="i" class="flex justify-between"><span>{{ formatDate(m.date) }}</span><span :class="m.state === 'ABSENT' ? 'text-bad' : 'text-quiet'">{{ STATES[m.state] }}{{ m.minutes ? `, ${m.minutes} minutes` : '' }}</span></li></ul></details></section>
        <section v-if="child.behaviour.length" class="panel p-5" aria-label="From the teachers"><h2 class="text-base font-semibold">From the teachers</h2><ul class="mt-2 divide-y divide-line"><li v-for="(b, i) in child.behaviour" :key="i" class="flex gap-2 py-2"><UIcon :name="b.kind === 'PRAISE' ? 'i-lucide-star' : 'i-lucide-message-circle'" class="mt-0.5 size-4 shrink-0" :class="b.kind === 'PRAISE' ? 'text-warning' : 'text-quiet'" /><span><span class="font-medium">{{ b.name }}</span><span class="text-quiet">, {{ formatDate(b.date) }}</span><span v-if="b.text" class="block break-words whitespace-pre-line">{{ b.text }}</span></span></li></ul></section>
        <section v-if="child.notices.length > waiting.length" class="panel p-5" aria-label="Notices"><h2 class="text-base font-semibold">Notices</h2><ul class="mt-2 divide-y divide-line"><li v-for="n in child.notices.filter((x) => !waiting.includes(x))" :key="n.id" class="py-2"><details><summary class="cursor-pointer"><span class="font-medium">{{ n.name }}</span><span class="text-quiet">, {{ formatDate(n.date) }}</span><span v-if="n.yes !== null" class="ml-2" :class="n.yes ? 'text-success' : 'text-bad'">You said {{ n.yes ? 'yes' : 'no' }}</span></summary><p class="mt-1 break-words whitespace-pre-line">{{ n.text }}</p><a v-if="n.file" :href="`${path}/file/notice/${n.id}`" class="link">Open the file</a><button v-if="n.open && f.parent" type="button" class="link mt-1 block" @click="answer(n, !n.yes)">Change it to {{ n.yes ? 'no' : 'yes' }}</button></details></li></ul></section>
        <section v-if="f.holidays.length" class="panel p-5" aria-label="No school"><h2 class="text-base font-semibold">No school</h2><ul class="mt-2 space-y-1"><li v-for="h in f.holidays" :key="h.firstDay" class="flex justify-between gap-3"><span>{{ h.name }}</span><span class="text-quiet">{{ range(h.firstDay, h.lastDay) }}</span></li></ul></section>
      </template>

      <section v-else-if="tab === 'week'" class="panel p-5" aria-label="Timetable">
        <div class="mb-4 flex flex-wrap gap-1" role="group" aria-label="Day"><button v-for="d in DAYS.filter((x) => f!.days.includes(x))" :key="d" type="button" class="rounded-md border px-3 py-1.5" :class="d === shownDay ? 'border-brand bg-brand/10 font-medium' : 'border-line'" :aria-pressed="d === shownDay" @click="day = d">{{ dayName(d) }}</button></div>
        <p v-if="!lessons.length" class="text-quiet">No lessons on this day.</p>
        <ol class="space-y-2"><li v-for="(l, i) in lessons" :key="i" class="flex items-center gap-4 rounded-md border-l-4 p-3" :class="colour(l.colour)"><span class="w-24 shrink-0 text-quiet tabular-nums">{{ l.starts }} – {{ l.ends }}</span><span><span class="block font-medium">{{ l.subject }}</span><span class="text-quiet">{{ [l.teacher, l.room].filter(Boolean).join(', ') }}</span></span></li></ol>
      </section>

      <template v-else-if="tab === 'marks'">
        <section v-for="c in child.cards" :key="c.id" class="panel p-5" :aria-label="`Report card, ${c.term}`"><div class="flex flex-wrap items-start justify-between gap-2"><h2 class="text-base font-semibold">Report card, {{ c.term }}</h2><p v-if="c.average" class="text-right"><span class="text-lg font-semibold">{{ c.grade ? `${c.grade}, ` : '' }}{{ formatNumber(c.average, 1) }}%</span><span v-if="c.place" class="block text-quiet">Place {{ c.place }} of {{ c.outOf }}</span></p></div>
          <table class="mt-3 w-full"><caption class="sr-only">Subjects</caption><thead><tr class="border-b border-line text-left text-quiet"><th scope="col" class="py-1.5 font-normal">Subject</th><th scope="col" class="py-1.5 text-right font-normal">Mark</th><th scope="col" class="py-1.5 pl-4 font-normal">Grade</th></tr></thead><tbody><tr v-for="s in c.subjects" :key="s.subject" class="border-b border-line last:border-0"><th scope="row" class="py-2 text-left font-medium">{{ s.subject }}<span v-if="s.teacher || s.remark" class="block font-normal text-quiet">{{ [s.teacher, s.remark].filter(Boolean).join(': ') }}</span></th><td class="py-2 text-right tabular-nums">{{ s.percent === null ? '' : `${formatNumber(s.percent, 1)}%` }}</td><td class="py-2 pl-4">{{ s.grade }}</td></tr></tbody></table>
          <p v-if="c.remark" class="mt-3 rounded-md bg-canvas p-3 break-words whitespace-pre-line">{{ c.remark }}</p><p class="mt-3 text-quiet">{{ many(c.absent, 'day') }} missed, late {{ many(c.late, 'time') }}.</p></section>
        <section v-if="child.subjects.length" class="panel p-5" aria-label="This year"><h2 class="text-base font-semibold">This year<span v-if="child.average" class="font-normal text-quiet">, average {{ formatNumber(child.average, 1) }}%</span></h2><ul class="mt-3 space-y-3"><li v-for="s in child.subjects" :key="s.name"><div class="flex justify-between"><span>{{ s.name }}</span><span class="tabular-nums">{{ s.grade ? `${s.grade}, ` : '' }}{{ formatNumber(s.percent, 1) }}%</span></div><div class="mt-1 h-1.5 overflow-hidden rounded-full bg-line" aria-hidden="true"><div class="h-full rounded-full bg-brand" :style="{ width: `${Math.min(100, Number(s.percent))}%` }" /></div></li></ul></section>
        <section class="panel p-5" aria-label="Marks"><h2 class="text-base font-semibold">Marks</h2><p v-if="!child.marks.length" class="mt-2 text-quiet">No marks are published yet.</p><ul class="mt-2 divide-y divide-line"><li v-for="(m, i) in child.marks" :key="i" class="flex justify-between gap-3 py-2"><span><span class="font-medium">{{ m.subject }}</span>, {{ m.name }}<span class="block text-quiet">{{ formatDate(m.date) }}{{ m.remark ? `, ${m.remark}` : '' }}</span></span><span class="shrink-0 font-medium tabular-nums">{{ m.missed ? 'Missed' : `${m.points} of ${m.most}` }}</span></li></ul></section>
      </template>

      <template v-else>
        <section v-for="b in child.bills" :key="b.enrolment" class="panel p-5" :aria-label="`Bill, ${b.year}`"><h2 class="text-base font-semibold">{{ b.year }}</h2><ul class="mt-2 divide-y divide-line"><li v-for="(l, i) in b.lines" :key="i" class="flex justify-between gap-3 py-1.5"><span>{{ l.text }}<span class="block text-xs text-quiet">{{ formatDate(l.on) }}</span></span><span class="tabular-nums">{{ l.amount }}</span></li></ul>
          <dl class="mt-3 space-y-1 border-t border-line pt-3"><div class="flex justify-between"><dt class="text-quiet">Together</dt><dd class="tabular-nums">{{ b.charged }}</dd></div><div class="flex justify-between"><dt class="text-quiet">Paid</dt><dd class="tabular-nums">{{ b.paid }}</dd></div><div v-if="b.left" class="flex justify-between text-base font-semibold"><dt>Still to pay</dt><dd class="tabular-nums">{{ b.left }}</dd></div><p v-else class="flex items-center gap-1.5 text-success"><UIcon name="i-lucide-check" class="size-4" />Everything is paid</p></dl>
          <UButton v-if="b.now" class="mt-4" :loading="act.busy.value" @click="pay(b.enrolment)">Pay {{ b.now }} now</UButton></section>
      </template>
    </template>
  </main>
</template>

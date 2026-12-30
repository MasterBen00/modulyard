<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import ExerciseChart from './ExerciseChart.vue'
import GoalList from './GoalList.vue'
import HealthForm from './HealthForm.vue'
import ProgressChart from './ProgressChart.vue'
import VisitGrid from './VisitGrid.vue'
import WorkoutForm from './WorkoutForm.vue'
import { COUNTS, MUSCLES, STATES, many, plain, type Body, type Choice, type Goal, type Lift, type Muscle, type Question, type Session, type Subscription, type Used } from './kit'

/** The page of one member behind its own address: today's training, progress, challenges and the bill. */
interface Place { name: string | null; place: number; score: string; percent: number | null }
interface Me {
  company: string; name: string; number: string; today: string; weight: string; length: string; board: boolean; healthState: string; questions: Question[]; subscription: Subscription | null; session: Session | null; month: number; weeks: number; days: string[]
  workouts: { id: string; date: string; day: string | null; minutes: number | null; bests: string | null; text: string | null; reply: string | null; volume: string }[]; goals: Goal[]; body: Body[]; lifts: Lift[]; exercises: Used[]; muscles: Muscle[]
  challenges: { id: string; name: string; kind: string; about: string | null; prize: string | null; firstDay: string; lastDay: string; target: string | null; joined: boolean; board: Place[]; me: Place | null }[]
  bookings: { name: string; date: string; time: string }[]; bill: { lines: { text: string; on: string; amount: string }[]; left: string | null; now: string | null } | null; locker: string | null
}
const TABS: [string, string][] = [['train', 'Train'], ['progress', 'Progress'], ['challenges', 'Challenges'], ['me', 'Me']]
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const path = `/api/open/gym/${route.params.company as string}/me/${route.params.key as string}`
const day = ref('')
const { data: m, error } = useQuery({ queryKey: computed(() => ['open-train', path, day.value]), queryFn: () => get<Me>(`${path}${day.value ? `?day=${encodeURIComponent(day.value)}` : ''}`), retry: false, placeholderData: (x) => x })
const { data: exercises } = useQuery({ queryKey: ['open-train', path, 'exercises'], queryFn: () => get<Choice[]>(`${path}/exercises`), retry: false, staleTime: 600_000 })
const refresh = () => client.invalidateQueries({ queryKey: ['open-train'] })
const tab = computed(() => (TABS.some(([k]) => k === route.query.tab) ? String(route.query.tab) : 'train'))
const result = ref<{ bests: string | null; goals: string[] } | null>(null)
async function saved(r: { bests: string | null; goals: string[] }) { result.value = r; day.value = ''; window.scrollTo(0, 0); await Promise.all([refresh(), client.invalidateQueries({ queryKey: ['gym', 'progress'] })]) }
const act = useForm()
const join = (id: string, joined: boolean) => act.submit(async () => { await post(`${path}/challenges/${id}${joined ? '/leave' : ''}`); await refresh() })
const showName = (board: boolean) => act.submit(async () => { await post(`${path}/board`, { board }); await refresh() })
const pay = () => act.submit(async () => { location.assign((await post<{ address: string }>(`${path}/pay`)).address) })

const f = reactive({ weight: '', fat: '', waist: '' })
const form = useForm()
const number = (s: string) => { const t = s.trim().replace(',', '.'); return t === '' ? null : /^\d{1,4}(\.\d{1,2})?$/.test(t) ? t : '-1' }
const measure = () => form.submit(async () => { await post(`${path}/measures`, { weight: number(f.weight), fat: number(f.fat), waist: number(f.waist) }); Object.assign(f, { weight: '', fat: '', waist: '' }); await refresh() })
const line = (key: 'weight' | 'fat' | 'waist') => (m.value?.body ?? []).filter((b) => b[key] !== null).map((b) => ({ date: b.date, value: Number(b[key]) }))
const most = computed(() => Math.max(1, ...(m.value?.muscles ?? []).map((x) => x.sets)))
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-2xl space-y-5 px-4 py-6 text-sm sm:py-10">
    <div v-if="error && !m" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this page</h1><p class="mt-2 text-quiet">Open the link in the newest email of your gym again, or ask at the front desk for a new one.</p></div>
    <USkeleton v-else-if="!m" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><p class="text-quiet">{{ m.company }}</p><h1 class="text-2xl font-semibold tracking-tight">Hello {{ m.name.split(' ')[0] }}</h1><p class="mt-1 text-quiet">{{ many(m.month, 'visit') }} in 30 days{{ m.weeks > 1 ? `, ${m.weeks} weeks in a row` : '' }}</p></header>
      <nav class="flex gap-1 border-b border-line" aria-label="Parts of this page"><button v-for="[k, t] in TABS" :key="k" type="button" class="-mb-px border-b-2 px-3 py-2.5" :class="tab === k ? 'border-brand font-medium' : 'border-transparent text-quiet'" :aria-current="tab === k ? 'page' : undefined" @click="router.replace({ query: { tab: k === 'train' ? undefined : k } })">{{ t }}</button></nav>
      <p v-if="act.problem.value" role="alert" class="text-bad">{{ act.problem.value }}</p>

      <template v-if="tab === 'train'">
        <section v-if="result" class="panel border-l-4 border-l-(--ui-success) p-4" role="status"><p class="text-base font-semibold">Well done!</p><p v-if="result.bests" class="mt-1">New best: {{ result.bests }}</p><p v-for="g in result.goals" :key="g" class="mt-1">You reached your goal: {{ g }}</p><p v-if="!result.bests && !result.goals.length" class="mt-1">Your workout is saved.</p></section>
        <section v-if="m.healthState === 'NONE' && m.questions.length" class="panel p-5" aria-label="Before you begin"><h2 class="mb-3 text-base font-semibold">Before you begin</h2><HealthForm :path="`${path}/health`" :questions="m.questions" :name="m.name" @saved="refresh" /></section>
        <section v-if="m.healthState === 'ASK'" class="panel border-l-4 border-l-(--ui-warning) p-5"><h2 class="text-base font-semibold">Please ask your doctor first</h2><p class="mt-1">After one of your answers about health, a doctor should agree before you train. Tell us at the front desk when they said yes.</p></section>
        <template v-else>
          <section v-if="m.session" class="panel p-4" aria-label="Your plan"><h2 class="text-base font-semibold">{{ m.session.name }}</h2><p class="text-quiet">Week {{ m.session.week }} of {{ m.session.weeks }}, until {{ formatDate(m.session.endsOn) }}</p><p v-if="m.session.about" class="mt-2 whitespace-pre-line">{{ m.session.about }}</p></section>
          <p v-else class="panel p-4">You have no plan yet. Ask your trainer for one, or choose the exercises yourself.</p>
          <WorkoutForm v-if="exercises" :path="`${path}/workouts`" :keep="route.params.key as string" :photos="`${path}/photo`" :session="m.session" :exercises :unit="m.weight" :today="m.today" @day="day = $event" @saved="saved" />
        </template>
      </template>

      <template v-else-if="tab === 'progress'">
        <section class="panel p-5" aria-label="Visits"><h2 class="text-base font-semibold">Twelve weeks</h2><VisitGrid class="mt-3" :days="m.days" :today="m.today" /></section>
        <section v-if="m.goals.length" class="panel p-5" aria-label="Goals"><h2 class="mb-3 text-base font-semibold">Goals</h2><GoalList :goals="m.goals" /></section>
        <section v-if="m.exercises.length" class="panel p-5" aria-label="Exercises"><h2 class="mb-3 text-base font-semibold">Exercises</h2><ExerciseChart :path :exercises="m.exercises" :unit="m.weight" />
          <details v-if="m.lifts.length" class="mt-4"><summary class="cursor-pointer">Best lifts</summary><ul class="mt-2 divide-y divide-line"><li v-for="l in m.lifts" :key="l.exercise" class="flex justify-between gap-2 py-1.5"><span>{{ l.name }}<span class="block text-xs text-quiet">{{ formatDate(l.date) }}</span></span><span class="tabular-nums">{{ plain(l.weight) }} {{ m.weight }} x {{ l.reps }}</span></li></ul></details>
          <div v-if="m.muscles.length" class="mt-4"><h3 class="text-xs font-medium text-quiet">Sets in the last four weeks</h3><ul class="mt-2 space-y-1.5"><li v-for="x in m.muscles" :key="x.muscle" class="grid grid-cols-[7rem_1fr_2rem] items-center gap-2 text-xs"><span>{{ MUSCLES[x.muscle] }}</span><span class="h-2 rounded-full bg-brand" :style="{ width: `${(x.sets / most) * 100}%` }" /><span class="text-right tabular-nums">{{ formatNumber(x.sets) }}</span></li></ul></div></section>
        <section class="panel space-y-4 p-5" aria-label="Body"><h2 class="text-base font-semibold">Body</h2><ProgressChart v-if="line('weight').length > 1" title="Weight" :unit="m.weight" :points="line('weight')" /><ProgressChart v-if="line('fat').length > 1" title="Body fat" unit="%" :points="line('fat')" /><ProgressChart v-if="line('waist').length > 1" title="Waist" :unit="m.length" :points="line('waist')" />
          <form class="space-y-3" novalidate @submit.prevent="measure"><div class="grid grid-cols-3 gap-3"><TextField v-model="f.weight" :label="`Weight, ${m.weight}`" inputmode="decimal" :error="form.fields.value.weight" /><TextField v-model="f.fat" label="Fat, %" inputmode="decimal" :error="form.fields.value.fat" /><TextField v-model="f.waist" :label="`Waist, ${m.length}`" inputmode="decimal" :error="form.fields.value.waist" /></div><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><UButton type="submit" color="neutral" variant="outline" :loading="form.busy.value">Save for today</UButton></form></section>
        <section class="panel p-5" aria-label="Workouts"><h2 class="text-base font-semibold">Workouts</h2><p v-if="!m.workouts.length" class="mt-2 text-quiet">Nothing yet. Your first one is waiting.</p><ul class="mt-2 divide-y divide-line"><li v-for="w in m.workouts" :key="w.id" class="py-2.5"><div class="flex justify-between gap-2"><span class="font-medium">{{ formatDate(w.date) }}{{ w.day ? `, day ${w.day}` : '' }}</span><span class="text-quiet">{{ [w.minutes ? `${w.minutes} min` : '', Number(w.volume) ? `${formatNumber(w.volume)} ${m.weight}` : ''].filter(Boolean).join(', ') }}</span></div><p v-if="w.bests" class="flex items-start gap-1 text-xs text-success"><UIcon name="i-lucide-trophy" class="mt-px size-3.5 shrink-0" />{{ w.bests }}</p><p v-if="w.text" class="mt-1 text-quiet break-words">{{ w.text }}</p><p v-if="w.reply" class="mt-1 rounded-md bg-canvas p-2 break-words whitespace-pre-line">Trainer: {{ w.reply }}</p></li></ul></section>
      </template>

      <template v-else-if="tab === 'challenges'">
        <p v-if="!m.challenges.length" class="panel p-5">No challenge is running now.</p>
        <section v-for="c in m.challenges" :key="c.id" class="panel p-5" :aria-label="c.name"><div class="flex items-start justify-between gap-3"><div><h2 class="text-base font-semibold">{{ c.name }}</h2><p class="text-quiet">{{ c.lastDay < m.today ? 'Ended' : 'Until' }} {{ formatDate(c.lastDay) }}</p></div><UButton v-if="c.lastDay >= m.today" size="sm" :color="c.joined ? 'neutral' : 'primary'" :variant="c.joined ? 'ghost' : 'solid'" :aria-label="c.joined ? `Leave ${c.name}` : `Join ${c.name}`" @click="join(c.id, c.joined)">{{ c.joined ? 'Leave' : 'Join' }}</UButton></div>
          <p v-if="c.about" class="mt-2 whitespace-pre-line">{{ c.about }}</p><p v-if="c.prize" class="mt-1 flex items-center gap-1.5"><UIcon name="i-lucide-gift" class="size-4 text-brand" />{{ c.prize }}</p>
          <div v-if="c.me && c.me.percent !== null" class="mt-3"><div class="h-2 overflow-hidden rounded-full bg-line" role="progressbar" :aria-label="c.name" :aria-valuenow="c.me.percent" aria-valuemin="0" aria-valuemax="100"><div class="h-full rounded-full" :class="c.me.percent >= 100 ? 'bg-success' : 'bg-brand'" :style="{ width: `${c.me.percent}%` }" /></div><p class="mt-1 text-xs text-quiet">{{ formatNumber(c.me.score) }} of {{ formatNumber(c.target!) }} {{ COUNTS[c.kind] }}</p></div>
          <ol v-if="c.board.length" class="mt-3 divide-y divide-line"><li v-for="(b, i) in c.board" :key="i" class="flex gap-3 py-1.5" :class="b.name === 'You' && 'font-semibold'"><span class="w-6 text-center">{{ b.place }}</span><span class="min-w-0 flex-1 truncate" :class="!b.name && 'text-quiet'">{{ b.name ?? 'A member' }}</span><span class="tabular-nums">{{ formatNumber(b.score) }}</span></li></ol></section>
        <label class="flex items-start gap-2"><input type="checkbox" class="mt-0.5" :checked="m.board" @change="showName(!m.board)"><span>Others may see my name in challenges<span class="block text-quiet">Without this you are shown as "A member".</span></span></label>
      </template>

      <template v-else>
        <section class="panel p-5" aria-label="Membership"><h2 class="text-base font-semibold">Membership</h2><p class="mt-2">Number {{ m.number }}</p><p v-if="m.subscription">{{ m.subscription.plan }}, {{ STATES[m.subscription.state]?.toLowerCase() }}{{ m.subscription.until ? `, ${m.subscription.ends ? 'ends' : 'paid until'} ${formatDate(m.subscription.until)}` : '' }}</p><p v-else class="text-quiet">No membership runs now.</p><p v-if="m.locker">Locker {{ m.locker }}</p></section>
        <section class="panel p-5" aria-label="Classes you booked"><h2 class="text-base font-semibold">Classes you booked</h2><p v-if="!m.bookings.length" class="mt-2 text-quiet">None.</p><ul class="mt-2 divide-y divide-line"><li v-for="(b, i) in m.bookings" :key="i" class="flex justify-between gap-3 py-2"><span class="font-medium">{{ b.name }}</span><span>{{ formatDate(b.date) }}, {{ b.time }}</span></li></ul></section>
        <section v-if="m.bill" class="panel p-5" aria-label="Bill"><h2 class="text-base font-semibold">Bill</h2><ul class="mt-2 divide-y divide-line"><li v-for="(l, i) in m.bill.lines" :key="i" class="flex justify-between gap-3 py-2"><span>{{ l.text }}<span class="block text-xs text-quiet">{{ formatDate(l.on) }}</span></span><span class="tabular-nums">{{ l.amount }}</span></li></ul><p class="mt-3 font-medium">{{ m.bill.left ? `Still to pay: ${m.bill.left}` : 'Everything is paid.' }}</p><UButton v-if="m.bill.now" class="mt-3" :loading="act.busy.value" @click="pay">Pay {{ m.bill.now }}</UButton></section>
      </template>
    </template>
  </main>
</template>

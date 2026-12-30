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
import ExerciseChart from './ExerciseChart.vue'
import GoalList from './GoalList.vue'
import HealthForm from './HealthForm.vue'
import ProgressChart from './ProgressChart.vue'
import VisitGrid from './VisitGrid.vue'
import { MUSCLES, STATES, plain, type Body, type Goal, type Lift, type Muscle, type Question, type Subscription, type Used, type Warning } from './kit'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface About {
  subscription: Subscription | null; warnings: Warning[]; last: string | null; month: number; weeks: number; locker: { id: string; name: string; lastDay: string | null } | null; plan: string | null; planName: string | null; planEnds: string | null; goals: Goal[]; body: Body[]; lifts: Lift[]; muscles: Muscle[]; exercises: Used[]
  health: string | null; canTrain: boolean; canDesk: boolean; days: string[]
}
const client = useQueryClient()
const { data: a } = useQuery({ queryKey: computed(() => ['side', 'gym', props.record.id]), queryFn: () => get<About>(`/api/gym/members/${props.record.id}`) })
const { data: units } = useQuery({ queryKey: ['gym', 'units'], queryFn: () => get<{ weight: string; length: string }>('/api/gym/units'), staleTime: 600_000 })
const active = computed(() => props.record.values.state === 'ACTIVE' && !props.record.archived)
const name = computed(() => String(props.record.values.name))
const refresh = () => Promise.all(['record', 'list', 'side', 'gym'].map((k) => client.invalidateQueries({ queryKey: [k] })))
const line = (key: 'weight' | 'fat' | 'waist') => (a.value?.body ?? []).filter((b) => b[key] !== null).map((b) => ({ date: b.date, value: Number(b[key]) }))
const most = computed(() => Math.max(1, ...(a.value?.muscles ?? []).map((m) => m.sets)))
const link = { memberId: props.record.id }

const asking = ref(false)
const questions = ref<Question[]>([])
const ask = () => attempt(async () => { questions.value = await get<Question[]>('/api/gym/questions'); if (questions.value.length) asking.value = true; else toast('There are no health questions yet. Add them in Gym settings.', true) })
async function answered() { asking.value = false; toast('Saved'); await refresh() }
const page = ref('')
const show = () => attempt(async () => { page.value = (await get<{ address: string }>(`/api/gym/members/${props.record.id}/page`)).address })
const renew = () => attempt(async () => { page.value = (await post<{ address: string }>(`/api/gym/members/${props.record.id}/new-page`)).address }, 'The old address does not work any more')
const copy = () => attempt(() => navigator.clipboard.writeText(page.value), 'Copied')
const leaving = ref(false)
const on = ref(today())
const why = ref('')
const form = useForm()
async function leave() { if (await form.submit(() => post(`/api/gym/members/${props.record.id}/leave`, { on: on.value || null, why: why.value.trim() || null }))) { leaving.value = false; toast('Saved'); await refresh() } }
</script>

<template>
  <section v-if="a" class="panel p-4 text-sm" aria-label="Visits">
    <div class="flex items-start justify-between gap-2"><h2 class="font-semibold">Visits</h2><span class="text-xs text-quiet">{{ a.last ? `Last ${formatDate(a.last)}` : 'Never came' }}</span></div>
    <dl class="mt-3 grid grid-cols-2 gap-2 text-center"><div class="rounded-md bg-canvas p-2"><dt class="text-xs text-quiet">In 30 days</dt><dd class="text-lg font-semibold">{{ a.month }}</dd></div><div class="rounded-md bg-canvas p-2"><dt class="text-xs text-quiet">Weeks in a row</dt><dd class="text-lg font-semibold">{{ a.weeks }}</dd></div></dl>
    <VisitGrid class="mt-3" :days="a.days" :today="today()" />
    <ul v-if="a.warnings.length && active" class="mt-3 space-y-1 border-t border-line pt-3"><li v-for="w in a.warnings" :key="w.text" class="flex items-start gap-1.5"><UIcon :name="w.stop ? 'i-lucide-octagon-x' : 'i-lucide-info'" class="mt-0.5 size-4 shrink-0" :class="w.stop ? 'text-bad' : 'text-warning'" />{{ w.text }}</li></ul>
    <p v-if="a.subscription" class="mt-3 border-t border-line pt-3"><RouterLink :to="`/r/subscriptions.subscription/${a.subscription.id}`" class="link font-medium">{{ a.subscription.plan }}</RouterLink>, {{ STATES[a.subscription.state]?.toLowerCase() }}{{ a.subscription.until ? `, ${a.subscription.ends ? 'ends' : 'paid until'} ${formatDate(a.subscription.until)}` : '' }}</p>
    <UButton v-else-if="active && can('subscriptions.subscription.create')" class="mt-3" size="sm" color="neutral" variant="outline" to="/r/subscriptions.subscription/new">Sell a membership</UButton>
    <p v-if="a.locker" class="mt-2">Locker <RouterLink :to="`/r/gym.rent/${a.locker.id}`" class="link">{{ a.locker.name }}</RouterLink>{{ a.locker.lastDay ? ` until ${formatDate(a.locker.lastDay)}` : '' }}</p>
  </section>
  <section v-if="a && (a.plan || a.canTrain || a.exercises.length)" class="panel space-y-4 p-4 text-sm" aria-label="Training">
    <div><h2 class="font-semibold">Training</h2><p v-if="a.plan" class="mt-1"><RouterLink :to="`/r/gym.plan/${a.plan}`" class="link">{{ a.planName }}</RouterLink><span class="text-quiet"> until {{ formatDate(a.planEnds!) }}</span></p><p v-else class="mt-1 text-quiet">No plan yet.</p>
      <div v-if="active && a.canTrain" class="mt-2 flex flex-wrap gap-2"><UButton v-if="can('gym.workout.create')" size="sm" icon="i-lucide-dumbbell" :to="`/gym/train/${record.id}`">Workout</UButton><UButton v-if="can('gym.plan.create')" size="sm" color="neutral" variant="outline" :to="newWith('gym.plan', link, { memberId: name })">{{ a.plan ? 'New plan' : 'Make a plan' }}</UButton></div></div>
    <ExerciseChart v-if="a.exercises.length && units" :path="`/api/gym/members/${record.id}`" :exercises="a.exercises" :unit="units.weight" />
    <details v-if="a.lifts.length"><summary class="cursor-pointer">Best lifts</summary><ul class="mt-2 divide-y divide-line"><li v-for="l in a.lifts" :key="l.exercise" class="flex justify-between gap-2 py-1.5"><span>{{ l.name }}<span class="block text-xs text-quiet">{{ formatDate(l.date) }}</span></span><span class="text-right tabular-nums">{{ plain(l.weight) }} {{ units?.weight }} x {{ l.reps }}<span class="block text-xs text-quiet">once about {{ plain(l.once) }}</span></span></li></ul></details>
    <div v-if="a.muscles.length"><h3 class="text-xs font-medium text-quiet">Sets in the last four weeks</h3><ul class="mt-2 space-y-1.5"><li v-for="m in a.muscles" :key="m.muscle" class="grid grid-cols-[6.5rem_1fr_2rem] items-center gap-2 text-xs"><span>{{ MUSCLES[m.muscle] }}</span><span class="h-2 rounded-full bg-brand" :style="{ width: `${(m.sets / most) * 100}%` }" /><span class="text-right tabular-nums">{{ formatNumber(m.sets) }}</span></li></ul></div>
  </section>
  <section v-if="a && (can('gym.goal.view') || can('gym.measure.view'))" class="panel space-y-4 p-4 text-sm" aria-label="Goals and body">
    <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Goals and body</h2><span class="flex gap-1"><UButton v-if="active && can('gym.goal.create')" size="sm" color="neutral" variant="outline" :to="newWith('gym.goal', link, { memberId: name })">Goal</UButton><UButton v-if="active && can('gym.measure.create')" size="sm" color="neutral" variant="outline" :to="newWith('gym.measure', link, { memberId: name })">Measure</UButton></span></div>
    <GoalList v-if="a.goals.length" :goals="a.goals" links /><p v-else class="text-quiet">No goals yet. A number and a day help to keep going.</p>
    <ProgressChart v-if="line('weight').length > 1" title="Weight" :unit="units?.weight" :points="line('weight')" /><ProgressChart v-if="line('fat').length > 1" title="Body fat" unit="%" :points="line('fat')" /><ProgressChart v-if="line('waist').length > 1" title="Waist" :unit="units?.length" :points="line('waist')" />
  </section>
  <RunningBill type="gym.member" :id="record.id" title="Bill" empty="The rent of a locker and other things you add appear here. The membership has its own invoices." />
  <section v-if="active" class="panel p-4 text-sm" aria-label="More">
    <h2 class="font-semibold">More</h2>
    <div class="mt-3 flex flex-wrap gap-2">
      <RouterLink v-if="a?.health" :to="`/r/gym.health/${a.health}`" class="link w-full">Answers about health</RouterLink>
      <UButton v-if="can('gym.health.create')" size="sm" color="neutral" variant="outline" icon="i-lucide-heart-pulse" @click="ask">Health questions</UButton>
      <UButton v-if="can('gym.rent.create') && !a?.locker" size="sm" color="neutral" variant="outline" icon="i-lucide-lock" to="/gym/lockers">Rent a locker</UButton>
      <UButton v-if="can('gym.care.create')" size="sm" color="neutral" variant="outline" icon="i-lucide-message-circle-heart" :to="newWith('gym.care', link, { memberId: name })">Write down a talk</UButton>
      <template v-if="can('gym.member.edit')"><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-link" @click="show">Training page</UButton><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-log-out" @click="leaving = true">Leaves the gym</UButton></template>
    </div>
  </section>
  <ModalDialog v-if="asking" title="Health questions" @close="asking = false"><HealthForm :path="`/api/gym/members/${record.id}/health`" :questions :name @saved="answered" /></ModalDialog>
  <ModalDialog v-if="page" title="Training page" @close="page = ''"><div class="space-y-3 text-sm"><p>Here {{ name }} sees the plan, writes down workouts and pays the bill, without a password. Whoever has the address can open it.</p><p class="rounded-md bg-canvas p-3 break-all">{{ page }}</p><div class="flex flex-wrap justify-end gap-2"><UButton color="neutral" variant="ghost" @click="renew">Make a new address</UButton><UButton color="neutral" variant="outline" :to="page" target="_blank">Open it</UButton><UButton @click="copy">Copy</UButton></div></div></ModalDialog>
  <ModalDialog v-if="leaving" :title="`${name} leaves the gym`" @close="leaving = false"><form class="space-y-4 text-sm" novalidate @submit.prevent="leave"><TextField v-model="on" label="Last day" type="date" :max="today()" :error="form.fields.value.on" /><TextField v-model="why" label="Why" maxlength="500" /><p class="text-quiet">The plan is finished and the locker is free again. Cancel the membership on its subscription, so that no new invoice is made.</p><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end gap-2"><UButton type="button" color="neutral" variant="outline" @click="leaving = false">Cancel</UButton><UButton type="submit" :loading="form.busy.value">Save</UButton></div></form></ModalDialog>
</template>

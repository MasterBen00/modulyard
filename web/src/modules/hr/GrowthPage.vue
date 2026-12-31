<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref } from 'vue'
import { get, post, put } from '../../core/api'
import { formatDate, today } from '../../core/format'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import GoalDialog from './GoalDialog.vue'
import { goalStates, ratings, reviewStates, type Goal, type Growth, type Review } from './growth'
import SayDialog from './SayDialog.vue'
import WriteReview from './WriteReview.vue'

const { data, error } = useQuery({ queryKey: ['hr', 'growth'], queryFn: () => get<Growth>('/api/hr/growth') })
const goal = ref<{ goal?: Goal; team?: boolean } | null>(null)
const say = ref<{ title: string; label: string; help?: string; start?: string | null; button: string; send: (text: string) => Promise<unknown> } | null>(null)
const own = (r: Review) => (say.value = { title: 'Your own part', label: 'What went well, and what would you like to do better?', help: `${r.reviewer} and HR read this.`, start: r.selfText, button: 'Save', send: (text) => put(`/api/hr/growth/reviews/${r.id}/self`, { text }) })
const seen = (r: Review) => (say.value = { title: 'I have read it', label: 'Your answer, if you want to give one', help: 'It is kept with the review.', button: 'I have read it', send: (text) => post(`/api/hr/growth/reviews/${r.id}/seen`, { text }) })
const answer = (a: Growth['asked'][number]) => (say.value = { title: `Feedback on ${a.person}`, label: a.question, help: `The person who writes the review and HR read this. ${a.person} does not.`, button: 'Send', send: (text) => put(`/api/hr/growth/feedback/${a.id}`, { text }) })
const late = (g: Goal) => g.state === 'OPEN' && g.dueOn !== null && g.dueOn < today()
</script>

<template>
  <PageHeader title="Goals and reviews" />
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-72 rounded-xl" aria-label="Loading" />
  <div v-else class="grid grid-cols-1 items-start gap-6 text-sm xl:grid-cols-2">
    <section v-if="data.asked.length" class="panel min-w-0 xl:col-span-2" aria-label="Asked from you">
      <h2 class="border-b border-line px-5 py-3 text-base font-semibold">Asked from you</h2>
      <ul class="divide-y divide-line"><li v-for="a in data.asked" :key="a.id" class="flex flex-wrap items-center justify-between gap-3 px-5 py-3"><span class="min-w-0"><span class="block font-medium">Feedback on {{ a.person }}</span><span class="block break-words text-quiet">{{ a.question }}</span></span><UButton size="sm" @click="answer(a)">Answer</UButton></li></ul>
    </section>
    <template v-for="part in [{ title: 'My goals', goals: data.goals, team: false }, { title: 'Goals of my team', goals: data.teamGoals, team: true }]" :key="part.title">
      <section v-if="part.team ? data.team.length : data.employee" class="panel min-w-0" :aria-label="part.title">
        <div class="flex items-center justify-between gap-2 border-b border-line px-5 py-3"><h2 class="text-base font-semibold">{{ part.title }}</h2><UButton size="sm" icon="i-lucide-plus" @click="goal = { team: part.team }">New goal</UButton></div>
        <p v-if="!part.goals.length" class="p-5 text-quiet">No goals yet.</p>
        <ul v-else class="divide-y divide-line">
          <li v-for="g in part.goals" :key="g.id">
            <button type="button" class="block w-full px-5 py-3 text-left hover:bg-raised/60" @click="goal = { goal: g }">
              <span class="flex justify-between gap-3"><span class="min-w-0 font-medium break-words">{{ g.name }}</span><span class="shrink-0 tabular-nums">{{ g.state === 'OPEN' ? `${g.progress}%` : goalStates[g.state] }}</span></span>
              <span class="block" :class="late(g) ? 'text-bad' : 'text-quiet'">{{ [part.team && g.person, g.dueOn && `${late(g) ? 'Late, was due' : 'By'} ${formatDate(g.dueOn)}`].filter(Boolean).join(', ') }}</span>
              <span v-if="g.state === 'OPEN'" class="mt-2 block h-1.5 overflow-hidden rounded-full bg-raised" aria-hidden="true"><span class="block h-full rounded-full bg-primary" :style="{ width: `${g.progress}%` }" /></span>
            </button>
          </li>
        </ul>
      </section>
    </template>
    <section v-if="data.reviews.length" class="panel min-w-0" aria-label="My reviews">
      <h2 class="border-b border-line px-5 py-3 text-base font-semibold">My reviews</h2>
      <ul class="divide-y divide-line">
        <li v-for="r in data.reviews" :key="r.id" class="space-y-3 px-5 py-4">
          <div class="flex flex-wrap justify-between gap-2"><span><span class="block font-medium">{{ formatDate(r.startsOn) }} to {{ formatDate(r.endsOn) }}</span><span class="block text-quiet">Written by {{ r.reviewer }}<template v-if="r.asked">, {{ r.asked }} {{ r.asked === 1 ? 'colleague was' : 'colleagues were' }} asked</template></span></span><UBadge color="neutral" variant="subtle" class="self-start rounded-full">{{ reviewStates[r.state] }}</UBadge></div>
          <template v-if="r.state === 'WRITING'"><p v-if="r.selfText" class="break-words whitespace-pre-line">{{ r.selfText }}</p><UButton size="sm" :color="r.selfText ? 'neutral' : 'primary'" :variant="r.selfText ? 'outline' : 'solid'" @click="own(r)">{{ r.selfText ? 'Change your part' : 'Write your part' }}</UButton></template>
          <template v-else>
            <p class="break-words whitespace-pre-line">{{ r.text }}</p>
            <p v-if="r.rating">Rating: {{ ratings[r.rating] }}.</p>
            <p v-if="r.plan" class="border-l-2 border-primary pl-3"><span class="block font-medium">What should get better<template v-if="r.planUntil"> by {{ formatDate(r.planUntil) }}</template></span><span class="block break-words whitespace-pre-line">{{ r.plan }}</span></p>
            <p v-if="r.answer"><span class="block font-medium">Your answer</span><span class="block break-words whitespace-pre-line">{{ r.answer }}</span></p>
            <UButton v-if="r.state === 'SHARED'" size="sm" @click="seen(r)">I have read it</UButton>
          </template>
        </li>
      </ul>
    </section>
    <section v-if="data.writing.length" class="panel min-w-0" aria-label="Reviews you write">
      <h2 class="border-b border-line px-5 py-3 text-base font-semibold">Reviews you write</h2>
      <details v-for="r in data.writing" :key="r.id" class="border-b border-line last:border-0">
        <summary class="flex cursor-pointer items-center justify-between gap-3 px-5 py-3 hover:bg-raised/60"><span><span class="block font-medium">{{ r.person }}</span><span class="block" :class="r.state === 'WRITING' && r.dueOn < today() ? 'text-bad' : 'text-quiet'">{{ r.state === 'WRITING' ? `Share it by ${formatDate(r.dueOn)}` : `Shared on ${formatDate(r.sharedOn!)}` }}</span></span><UBadge color="neutral" variant="subtle" class="rounded-full">{{ reviewStates[r.state] }}</UBadge></summary>
        <div class="px-5 pt-1 pb-5"><WriteReview v-if="r.state === 'WRITING'" :review="r" :colleagues="data.colleagues" /><template v-else><p class="break-words whitespace-pre-line">{{ r.text }}</p><p v-if="r.answer" class="mt-3"><span class="block font-medium">{{ r.person }} answered</span><span class="block break-words whitespace-pre-line">{{ r.answer }}</span></p></template></div>
      </details>
    </section>
    <UEmpty v-if="!data.employee && !data.writing.length && !data.asked.length" class="panel py-14 xl:col-span-2" variant="naked" icon="i-lucide-target" title="Nothing here yet" description="Your login is not linked to an employee yet. Ask HR to choose it under &quot;Signs in as&quot;." :actions="can('hr.employee.create') ? [{ label: 'Open employees', to: '/r/hr.employee' }] : undefined" />
  </div>
  <GoalDialog v-if="goal" :goal="goal.goal" :team="goal.team ? data?.team : undefined" @close="goal = null" />
  <SayDialog v-if="say" v-bind="say" @close="say = null" />
</template>

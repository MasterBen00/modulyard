<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { today } from '../../core/format'
import { newWith, type Rec } from '../../core/records/types'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { toast } from '../../core/ui/toast'
import WorkoutForm from './WorkoutForm.vue'
import type { Choice, Session } from './kit'

/** A trainer writes down a workout next to the member. */
const route = useRoute()
const client = useQueryClient()
const member = computed(() => route.params.member as string)
const day = ref('')
const { data: m, error } = useQuery({ queryKey: computed(() => ['record', 'gym.member', member.value, 'name']), queryFn: async () => (await get<{ record: Rec }>(`/api/records/gym.member/${member.value}`)).record.values })
const { data: session, isPending } = useQuery({ queryKey: computed(() => ['gym', 'today', member.value, day.value]), queryFn: async () => (await get<Session | ''>(`/api/gym/members/${member.value}/today${day.value ? `?day=${encodeURIComponent(day.value)}` : ''}`)) || null, placeholderData: (x) => x, refetchOnWindowFocus: false })
const { data: units } = useQuery({ queryKey: ['gym', 'units'], queryFn: () => get<{ weight: string }>('/api/gym/units'), staleTime: 600_000 })
const { data: exercises } = useQuery({ queryKey: ['gym', 'exercises'], queryFn: async () => (await post<{ rows: Rec[] }>('/api/records/gym.exercise/find', { size: 200, sort: 'name' })).rows.map((r): Choice => ({ id: r.id, name: String(r.values.name), kind: String(r.values.kind) })) })
const result = ref<{ id: string; bests: string | null; goals: string[] } | null>(null)
async function saved(r: { id: string; bests: string | null; goals: string[] }) { result.value = r; day.value = ''; toast('Saved'); window.scrollTo(0, 0); await Promise.all(['gym', 'side', 'record', 'list'].map((k) => client.invalidateQueries({ queryKey: [k] }))) }
</script>

<template>
  <PageHeader :title="m ? `Workout of ${m.name}` : 'Workout'" :note="session ? `${session.name}, week ${session.week} of ${session.weeks}` : undefined"><UButton color="neutral" variant="outline" :to="`/r/gym.member/${member}`">Member</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="isPending || !m || !units || !exercises" class="h-96 max-w-2xl rounded-xl" aria-label="Loading" />
  <div v-else class="max-w-2xl space-y-4 text-sm">
    <p v-if="m.healthState === 'ASK'" role="alert" class="panel border-l-4 border-l-(--ui-error) p-4">A doctor has to say yes before {{ m.name }} trains.</p>
    <p v-if="m.health" class="panel border-l-4 border-l-(--ui-warning) p-4 whitespace-pre-line">{{ m.health }}</p>
    <section v-if="result" class="panel p-4" role="status"><p class="font-semibold">The workout is saved.</p><p v-if="result.bests" class="mt-1 text-success">New best: {{ result.bests }}</p><p v-for="g in result.goals" :key="g" class="mt-1 text-success">Goal reached: {{ g }}</p><RouterLink :to="`/r/gym.workout/${result.id}`" class="link">Open it</RouterLink></section>
    <p v-if="!session" class="panel p-4">No plan yet, so choose the exercises below. <RouterLink v-if="can('gym.plan.create')" :to="newWith('gym.plan', { memberId: member }, { memberId: String(m.name) })" class="link">Make a plan</RouterLink></p>
    <WorkoutForm :path="`/api/gym/members/${member}/workouts`" :keep="member" :session="session ?? null" :exercises :unit="units.weight" :today="today()" @day="day = $event" @saved="saved" />
  </div>
</template>

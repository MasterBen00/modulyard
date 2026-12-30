<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, today } from '../../core/format'
import { newWith } from '../../core/records/types'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import { many } from './kit'

/** The members a trainer looks after, and what they wrote with their workouts. */
interface Trainee { id: string; name: string; photo: string | null; last: string | null; plan: string | null; planEnds: string | null; workouts: number; healthState: string; aim: string | null }
interface Talk { id: string; member: string; name: string; date: string; day: string | null; bests: string | null; text: string | null; answered: boolean }
const client = useQueryClient()
const route = useRoute()
const router = useRouter()
const all = computed(() => route.query.all === '1')
const { data: d, error } = useQuery({ queryKey: computed(() => ['gym', 'train', all.value]), queryFn: () => get<{ members: Trainee[]; workouts: Talk[]; canSeeAll: boolean }>(`/api/gym/train?all=${all.value}`) })
const words = ref<Record<string, string>>({})
const answer = (id: string) => attempt(async () => { await post(`/api/gym/workouts/${id}/reply`, { text: words.value[id] ?? '' }); delete words.value[id]; await client.invalidateQueries({ queryKey: ['gym', 'train'] }) }, 'The member sees it on their page')
const asked = computed(() => d.value?.workouts.filter((w) => w.text && !w.answered) ?? [])
const others = computed(() => d.value?.workouts.filter((w) => !(w.text && !w.answered)).slice(0, 15) ?? [])
const day = today()
const over = (m: Trainee) => !!m.planEnds && m.planEnds < day
</script>

<template>
  <PageHeader :title="all ? 'All members' : 'My members'"><label v-if="d?.canSeeAll" class="flex items-center gap-2 text-sm"><input type="checkbox" :checked="all" @change="router.replace({ query: { ...route.query, all: all ? undefined : '1' } })">Everybody</label></PageHeader>
  <p v-if="error && !d" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!d" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <div v-else class="grid grid-cols-1 gap-6 text-sm lg:grid-cols-[minmax(0,1fr)_22rem]">
    <section class="panel overflow-hidden" aria-label="Members"><p v-if="!d.members.length" class="p-4 text-quiet">{{ all ? 'There are no members yet.' : 'You are not the trainer of a member yet. Choose the trainer on the member.' }}</p>
      <ul v-else class="divide-y divide-line"><li v-for="m in d.members" :key="m.id" class="flex flex-wrap items-center gap-x-4 gap-y-2 p-3 sm:flex-nowrap"><span class="min-w-0 flex-1 basis-48"><RouterLink :to="`/r/gym.member/${m.id}`" class="link font-medium">{{ m.name }}</RouterLink><span v-if="m.healthState === 'ASK'" class="ml-2 text-xs text-bad">Waits for a doctor</span><span class="block truncate text-xs text-quiet">{{ m.aim ?? '' }}</span></span>
        <span class="w-32 text-xs"><span class="block" :class="m.last ? '' : 'text-warning'">{{ m.last ? `Here ${formatDate(m.last)}` : 'Never came' }}</span><span class="block text-quiet">{{ many(m.workouts, 'workout') }} in 4 weeks</span></span>
        <span class="w-40 truncate text-xs" :class="!m.plan || over(m) ? 'text-warning' : 'text-quiet'">{{ m.plan ?? 'No plan' }}<span v-if="m.planEnds" class="block">{{ over(m) ? 'ended' : 'until' }} {{ formatDate(m.planEnds) }}</span></span>
        <span class="flex gap-1"><UButton v-if="can('gym.workout.create')" size="sm" :to="`/gym/train/${m.id}`" :aria-label="`Workout with ${m.name}`">Workout</UButton><UButton v-if="can('gym.plan.create') && (!m.plan || over(m))" size="sm" color="neutral" variant="outline" :to="newWith('gym.plan', { memberId: m.id }, { memberId: m.name })" :aria-label="`Plan for ${m.name}`">Plan</UButton></span></li></ul></section>
    <div class="space-y-6">
      <section v-if="asked.length" class="panel border-l-4 border-l-brand p-4" aria-label="Members wrote to you"><h2 class="font-semibold">Members wrote to you</h2><ul class="mt-2 space-y-4"><li v-for="w in asked" :key="w.id"><p><RouterLink :to="`/r/gym.workout/${w.id}`" class="link font-medium">{{ w.name }}</RouterLink><span class="text-quiet">, {{ formatDate(w.date) }}</span></p><p class="mt-1 rounded-md bg-canvas p-2 break-words whitespace-pre-line">{{ w.text }}</p>
        <form v-if="can('gym.workout.view')" class="mt-2 flex gap-2" @submit.prevent="answer(w.id)"><input v-model="words[w.id]" class="input min-w-0" maxlength="2000" :aria-label="`Answer to ${w.name}`" placeholder="Your answer"><UButton type="submit" :disabled="!words[w.id]?.trim()">Send</UButton></form></li></ul></section>
      <section class="panel p-4" aria-label="Last workouts"><h2 class="font-semibold">Last two weeks</h2><p v-if="!others.length" class="mt-2 text-quiet">No workouts written down.</p><ul class="mt-2 divide-y divide-line"><li v-for="w in others" :key="w.id" class="py-2"><RouterLink :to="`/r/gym.workout/${w.id}`" class="link font-medium">{{ w.name }}</RouterLink><span class="text-xs text-quiet">, {{ formatDate(w.date) }}{{ w.day ? `, day ${w.day}` : '' }}</span><span v-if="w.bests" class="flex items-start gap-1 text-xs text-success"><UIcon name="i-lucide-trophy" class="mt-px size-3.5 shrink-0" />{{ w.bests }}</span></li></ul></section>
    </div>
  </div>
</template>

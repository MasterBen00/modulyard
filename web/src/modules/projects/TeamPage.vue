<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get } from '../../core/api'
import { formatNumber } from '../../core/format'
import { newWith } from '../../core/records/types'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { addDays, shortDay } from './days'

interface Week { room: string; booked: string; away: number; parts: { id: string; project: string; hours: string }[] }
interface Person { id: string; name: string; job: string | null; skills: string[]; weeks: Week[] }
interface Plan { from: string; weeks: string[]; people: Person[] }
const route = useRoute()
const router = useRouter()
const from = computed(() => (route.query.from as string) || '')
const { data, error } = useQuery({ queryKey: computed(() => ['list', 'team-plan', from.value]), queryFn: () => get<Plan>(`/api/projects/team${from.value ? `?from=${from.value}` : ''}`), retry: false })
const go = (days: number) => router.push({ query: { from: addDays(data.value!.from, days) } })
const skill = ref('')
const search = ref('')
const skills = computed(() => [...new Set((data.value?.people ?? []).flatMap((p) => p.skills))].sort())
const people = computed(() => (data.value?.people ?? []).filter((p) => (!skill.value || p.skills.includes(skill.value)) && `${p.name} ${p.job ?? ''}`.toLowerCase().includes(search.value.trim().toLowerCase())))
const over = (w: Week) => Number(w.booked) > Number(w.room)
const share = (w: Week) => (Number(w.room) ? Math.min(100, (Number(w.booked) / Number(w.room)) * 100) : Number(w.booked) ? 100 : 0)
const free = (w: Week) => Number(w.room) - Number(w.booked)
const words = (w: Week) => (over(w) ? `${formatNumber(String(-free(w)))} h too much` : !Number(w.room) ? 'Away' : free(w) ? `${formatNumber(String(free(w)))} h free` : 'Full')
</script>

<template>
  <PageHeader title="Team plan" note="Who is booked on which project, and who has room.">
    <UButton v-if="can('projects.booking.create')" icon="i-lucide-plus" :to="newWith('projects.booking', {}, {})">Book somebody</UButton>
  </PageHeader>
  <div class="mb-6 flex flex-wrap items-end gap-3">
    <input v-model="search" class="input max-w-60" type="search" placeholder="Find a person" aria-label="Find a person" />
    <select v-if="skills.length" v-model="skill" class="input w-auto" aria-label="Skill"><option value="">Every skill</option><option v-for="s in skills" :key="s">{{ s }}</option></select>
    <div class="flex gap-2"><UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Earlier weeks" :disabled="!data" @click="go(-28)" /><UButton color="neutral" variant="outline" to="/projects/team">This week</UButton><UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Later weeks" :disabled="!data" @click="go(28)" /></div>
  </div>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-72 rounded-xl" aria-label="Loading" />
  <UEmpty v-else-if="!people.length" icon="i-lucide-users" title="Nobody found" description="Try another name or skill." />
  <div v-else class="panel overflow-x-auto" tabindex="0" role="region" aria-label="Weeks of each person">
    <table class="w-full min-w-[56rem] text-sm">
      <thead class="bg-raised/50 text-left text-quiet"><tr><th class="sticky left-0 bg-raised px-4 py-2.5 font-medium">Person</th><th v-for="w in data.weeks" :key="w" class="px-3 py-2.5 font-medium whitespace-nowrap">{{ shortDay(w) }}</th></tr></thead>
      <tbody class="divide-y divide-line align-top">
        <tr v-for="p in people" :key="p.id">
          <th scope="row" class="sticky left-0 w-44 max-w-44 bg-panel px-4 py-3 text-left font-medium"><span class="block break-words">{{ p.name }}</span><span v-if="p.job" class="block font-normal text-quiet">{{ p.job }}</span><span v-if="p.skills.length" class="block text-xs font-normal text-quiet">{{ p.skills.join(', ') }}</span></th>
          <td v-for="(w, i) in p.weeks" :key="i" class="px-3 py-3">
            <div class="h-1.5 overflow-hidden rounded-full bg-raised" aria-hidden="true"><div class="h-full rounded-full" :class="over(w) ? 'bg-error' : 'bg-brand'" :style="{ width: `${share(w)}%` }" /></div>
            <p class="mt-1.5 whitespace-nowrap" :class="over(w) ? 'text-bad' : 'text-quiet'">{{ words(w) }}</p>
            <p v-if="w.away && Number(w.room)" class="text-xs text-quiet">{{ w.away }} {{ w.away === 1 ? 'day' : 'days' }} away</p>
            <p v-for="b in w.parts" :key="b.id" class="mt-1 text-xs"><RouterLink class="link break-words" :to="`/r/projects.booking/${b.id}`">{{ b.project }}</RouterLink> {{ formatNumber(b.hours) }} h</p>
          </td>
        </tr>
      </tbody>
    </table>
  </div>
</template>

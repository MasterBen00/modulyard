<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatDate, today } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import ShowMore from '../../core/ui/ShowMore.vue'
import { useFirst } from '../../core/ui/first'
import { hours, plus, type Figures, type Request, type Session } from './hr'
import RequestList from './RequestList.vue'

interface Row { id: string; name: string; department: string | null; figures: Figures; sessions: Session[]; in: boolean }
const day = ref(today())
const { data, error } = useQuery({ queryKey: computed(() => ['hr', 'team', day.value]), queryFn: () => get<{ people: Row[]; waiting: Request[] }>(`/api/hr/team?day=${day.value}`), placeholderData: (before) => before })
function how(r: Row): { text: string; color: 'neutral' | 'warning' | 'success' | 'error' } {
  const f = r.figures
  if (r.in && day.value === today()) return { text: f.lateMinutes ? `At work, late ${hours(f.lateMinutes)}` : 'At work', color: f.lateMinutes ? 'warning' : 'success' }
  if (f.incomplete) return { text: 'A time is missing', color: 'warning' }
  if (Number(f.paidLeave) + Number(f.unpaidLeave) >= 1) return { text: 'On leave', color: 'neutral' }
  if (Number(f.absent)) return { text: 'Absent', color: 'error' }
  if (r.sessions.length) return f.lateMinutes ? { text: `Late ${hours(f.lateMinutes)}`, color: 'warning' } : { text: 'Worked', color: 'success' }
  return f.holiday ? { text: f.holiday, color: 'neutral' } : f.shift ? { text: 'Not here yet', color: 'neutral' } : { text: 'Day off', color: 'neutral' }
}
const { shown, left, more } = useFirst(() => data.value?.people, 100, day)
</script>

<template>
  <PageHeader title="My team">
    <div class="flex items-center gap-1">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Day before" @click="day = plus(day, -1)" />
      <input v-model="day" type="date" class="input w-auto" aria-label="Day" required :max="today()" />
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Day after" :disabled="day >= today()" @click="day = plus(day, 1)" />
    </div>
  </PageHeader>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-72 rounded-xl" aria-label="Loading" />
  <UEmpty v-else-if="!data.people.length && !data.waiting.length" class="panel py-14" variant="naked" icon="i-lucide-users" title="Nobody to show" description="People you manage appear here, with what they ask you for." />
  <div v-else class="grid grid-cols-1 items-start gap-6 xl:grid-cols-2">
    <section class="panel min-w-0" aria-label="Waiting for you">
      <h2 class="border-b border-line px-5 py-3 font-semibold">Waiting for you</h2>
      <p v-if="!data.waiting.length" class="p-5 text-sm text-quiet">Everything is answered.</p>
      <RequestList v-else :requests="data.waiting" names />
    </section>
    <section class="panel min-w-0" aria-label="People">
      <h2 class="border-b border-line px-5 py-3 font-semibold">{{ day === today() ? 'Today' : formatDate(day) }}</h2>
      <ul class="divide-y divide-line text-sm">
        <li v-for="p in shown" :key="p.id">
          <RouterLink :to="`/hr/time/${p.id}`" class="flex items-center gap-3 px-5 py-3 hover:bg-raised/60">
            <UAvatar :alt="p.name" size="sm" />
            <span class="min-w-0 flex-1"><span class="block truncate font-medium">{{ p.name }}</span><span class="block truncate text-quiet tabular-nums">{{ p.sessions.map((s) => `${s.from ?? '?'} to ${s.to ?? '…'}`).join(', ') || p.department || p.figures.shift }}</span></span>
            <UBadge :color="how(p).color" variant="subtle" class="max-w-40 shrink-0 rounded-full"><span class="truncate">{{ how(p).text }}</span></UBadge>
          </RouterLink>
        </li>
      </ul>
      <ShowMore :left @more="more" />
    </section>
  </div>
</template>

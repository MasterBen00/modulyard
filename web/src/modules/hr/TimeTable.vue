<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatDate, today } from '../../core/format'
import CorrectionDialog from './CorrectionDialog.vue'
import { hours, monday, plus, weekday, type Figures, type Session, type Totals } from './hr'

const props = defineProps<{ employee: string; own?: boolean }>()
const from = ref(monday())
const to = computed(() => plus(from.value, 6))
const { data, error } = useQuery({
  queryKey: computed(() => ['hr', 'time', props.employee, from.value]),
  queryFn: () => get<{ days: { figures: Figures; sessions: Session[] }[]; totals: Totals }>(`/api/hr/people/${props.employee}/time?from=${from.value}&to=${to.value}`),
  placeholderData: (before) => before,
})
const correcting = ref<{ day: string; sessions: Session[] } | null>(null)
function notes(f: Figures): { text: string; bad?: boolean }[] {
  return [
    f.holiday ? { text: f.holiday } : f.dayOff ? { text: 'Day off' } : null,
    Number(f.paidLeave) + Number(f.unpaidLeave) >= 1 ? { text: 'On leave' } : Number(f.paidLeave) + Number(f.unpaidLeave) > 0 ? { text: 'Half day of leave' } : null,
    f.lateMinutes ? { text: `Late ${hours(f.lateMinutes)}`, bad: true } : null,
    f.earlyMinutes ? { text: `Left early ${hours(f.earlyMinutes)}`, bad: true } : null,
    f.overtimeMinutes ? { text: `Overtime ${hours(f.overtimeMinutes)}` } : null,
    Number(f.absent) ? { text: 'Absent', bad: true } : null,
    f.incomplete && f.date < today() ? { text: 'A time is missing', bad: true } : null,
  ].filter((n) => n !== null)
}
</script>

<template>
  <section class="panel" aria-label="Working time">
    <div class="flex flex-wrap items-center justify-between gap-2 border-b border-line px-5 py-3">
      <h2 class="font-semibold">Working time</h2>
      <div class="flex items-center gap-1">
        <UButton color="neutral" variant="ghost" icon="i-lucide-chevron-left" aria-label="Week before" @click="from = plus(from, -7)" />
        <span class="text-sm tabular-nums">{{ formatDate(from) }} to {{ formatDate(to) }}</span>
        <UButton color="neutral" variant="ghost" icon="i-lucide-chevron-right" aria-label="Week after" @click="from = plus(from, 7)" />
      </div>
    </div>
    <p v-if="error" role="alert" class="p-5 text-sm text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="m-5 h-48" aria-label="Loading" />
    <p v-else-if="!data.days.length" class="p-5 text-sm text-quiet">There is no work in this week.</p>
    <ul v-else class="divide-y divide-line text-sm">
      <li v-for="d in data.days" :key="d.figures.date" class="flex items-center gap-3 px-5 py-2.5" :class="d.figures.date === today() && 'bg-raised/60'">
        <span class="w-20 shrink-0"><span class="block font-medium">{{ weekday(d.figures.date) }}</span><span class="block text-xs text-quiet tabular-nums">{{ formatDate(d.figures.date) }}</span></span>
        <span class="min-w-0 flex-1">
          <span v-for="s in d.sessions" :key="s.id" class="mr-3 inline-block whitespace-nowrap tabular-nums">{{ s.from ?? '?' }} to {{ s.to ?? (d.figures.date === today() ? 'now' : '?') }}</span>
          <span v-if="!d.sessions.length && !notes(d.figures).length" class="text-quiet">{{ d.figures.shift ?? 'Nothing planned' }}</span>
          <span v-for="n in notes(d.figures)" :key="n.text" class="mr-3 inline-block text-xs" :class="n.bad ? 'text-bad' : 'text-quiet'">{{ n.text }}</span>
        </span>
        <span class="shrink-0 text-right tabular-nums"><span class="sr-only">Worked </span>{{ d.figures.workedMinutes ? hours(d.figures.workedMinutes) : '' }}</span>
        <UButton v-if="own && d.figures.date <= today()" size="sm" color="neutral" variant="ghost" icon="i-lucide-pencil" :aria-label="`Correct ${formatDate(d.figures.date)}`" @click="correcting = { day: d.figures.date, sessions: d.sessions }" />
      </li>
    </ul>
    <p v-if="data?.days.length" class="flex flex-wrap justify-between gap-x-6 border-t border-line px-5 py-3 text-sm tabular-nums"><span>Worked <strong class="font-semibold">{{ hours(data.totals.workedMinutes) }}</strong> of {{ hours(data.totals.expectedMinutes) }} hours</span><span v-if="data.totals.overtimeMinutes" class="text-quiet">Overtime {{ hours(data.totals.overtimeMinutes) }}</span></p>
    <CorrectionDialog v-if="correcting" :day="correcting.day" :sessions="correcting.sessions" @close="correcting = null" />
  </section>
</template>

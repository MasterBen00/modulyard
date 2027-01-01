<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, put } from '../../core/api'
import { formatDate, today } from '../../core/format'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import ShowMore from '../../core/ui/ShowMore.vue'
import { useFirst } from '../../core/ui/first'
import { attempt } from '../../core/ui/toast'
import { monday, plus, useRefresh, week, weekday } from './hr'

interface Slot { day: string; shiftId: string | null; shift: string | null; from: string | null; to: string | null; rostered: boolean; planned: boolean; holiday: string | null; away: string | null; employed: boolean }
interface Row { id: string; name: string; department: string | null; mayChange: boolean; days: Slot[] }
interface Roster { people: Row[]; shifts: { id: string; name: string; starts: string; ends: string }[]; departments: { id: string; name: string }[] }
const refresh = useRefresh()
const from = ref(monday())
const department = ref('')
const days = computed(() => week(from.value))
const chosen = ref(today())
const { data, error } = useQuery({
  queryKey: computed(() => ['hr', 'roster', from.value, department.value]),
  queryFn: () => get<Roster>(`/api/hr/roster?from=${from.value}&to=${days.value[6]}${department.value ? `&department=${department.value}` : ''}`), placeholderData: (before) => before, retry: false,
})
function move(n: number) {
  from.value = plus(from.value, n)
  chosen.value = plus(chosen.value, n)
}
const may = (row: Row, s: Slot) => row.mayChange && s.employed && (s.day >= today() || can('hr.roster.edit'))
const value = (s: Slot) => (!s.rostered ? '' : s.shiftId ?? 'OFF')
const usual = (s: Slot) => (s.rostered ? 'As usual' : s.holiday ? s.holiday : s.shift ? `${s.shift} ${s.from}` : s.planned ? 'Off' : 'Not planned')
async function change(row: Row, s: Slot, to: string) {
  await attempt(() => put('/api/hr/roster', { employeeId: row.id, day: s.day, shiftId: to && to !== 'OFF' ? to : null, clear: !to }))
  await refresh()
}
const { shown, left, more } = useFirst(() => data.value?.people, 50, department)
</script>

<template>
  <PageHeader title="Roster" :note="data && !data.people.some((p) => p.mayChange) ? 'Your days. Ask your manager for a change, or swap a shift.' : 'Everybody follows their usual week. Change single days here.'">
    <select v-if="data?.departments.length" v-model="department" class="input w-auto max-w-48" aria-label="Department"><option value="">Everybody</option><option v-for="d in data.departments" :key="d.id" :value="d.id">{{ d.name }}</option></select>
    <div class="flex items-center gap-1">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Week before" @click="move(-7)" />
      <span class="text-center text-sm font-medium tabular-nums" aria-live="polite">{{ formatDate(from) }} to {{ formatDate(days[6]) }}</span>
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Week after" @click="move(7)" />
    </div>
  </PageHeader>
  <UEmpty v-if="error" class="panel py-14" variant="naked" icon="i-lucide-calendar-range" title="No roster to show" description="Managers see the roster of their team here. Your own days are on My HR." />
  <USkeleton v-else-if="!data" class="h-72 rounded-xl" aria-label="Loading" />
  <UEmpty v-else-if="!data.people.length" class="panel py-14" variant="naked" icon="i-lucide-users" title="Nobody here" description="Add employees first, or choose another department." />
  <template v-else>
    <div class="mb-4 flex gap-1 lg:hidden" role="group" aria-label="Day">
      <button v-for="d in days" :key="d" type="button" class="min-w-0 flex-1 rounded-lg border py-2 text-center text-xs" :class="chosen === d ? 'border-brand bg-brand/10 font-semibold' : 'border-line bg-panel'" :aria-pressed="chosen === d" :aria-label="`${weekday(d)} ${formatDate(d)}`" @click="chosen = d"><span class="block">{{ weekday(d) }}</span><span class="block tabular-nums">{{ Number(d.slice(8)) }}</span></button>
    </div>
    <div class="panel overflow-x-auto">
      <table class="table lg:table-fixed">
        <thead><tr><th scope="col" class="lg:w-44">Name</th><th v-for="d in days" :key="d" scope="col" class="lg:table-cell lg:px-1.5!" :class="[d !== chosen && 'hidden', d === today() && 'text-brand']">{{ weekday(d) }} {{ Number(d.slice(8)) }}</th></tr></thead>
        <tbody>
          <tr v-for="p in shown" :key="p.id">
            <th scope="row" class="whitespace-normal!"><span class="block break-words">{{ p.name }}</span><span class="block font-normal text-quiet">{{ p.department }}</span></th>
            <td v-for="s in p.days" :key="s.day" class="align-top lg:table-cell lg:px-1.5!" :class="s.day !== chosen && 'hidden'">
              <span v-if="!s.employed" class="text-quiet">Not here</span>
              <template v-else>
                <select v-if="may(p, s)" class="input min-w-0 lg:px-2! lg:text-xs" :class="s.rostered ? 'border-brand font-medium' : !s.shift && 'text-quiet'" :aria-label="`${p.name}, ${formatDate(s.day)}`" :value="value(s)" @change="change(p, s, ($event.target as HTMLSelectElement).value)">
                  <option value="">{{ usual(s) }}</option><option v-for="shift in data.shifts" :key="shift.id" :value="shift.id">{{ shift.name }} {{ shift.starts }}</option><option value="OFF">Day off</option>
                </select>
                <span v-else :class="!s.shift && 'text-quiet'">{{ s.shift ? `${s.shift} ${s.from}` : s.holiday ?? (s.planned ? 'Off' : 'Not planned') }}</span>
                <span v-if="s.holiday && s.rostered" class="mt-1 block text-xs text-brand">{{ s.holiday }}</span>
                <span v-if="s.away" class="mt-1 block text-xs text-warning">{{ s.away === 'FULL' ? 'On leave' : 'Half day of leave' }}</span>
              </template>
            </td>
          </tr>
        </tbody>
      </table>
      <ShowMore :left @more="more" />
    </div>
    <p class="mt-3 text-xs text-quiet">A blue frame marks a day that differs from the usual week.</p>
  </template>
</template>

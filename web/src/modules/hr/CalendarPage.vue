<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatDate, today } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import ShowMore from '../../core/ui/ShowMore.vue'
import { useFirst } from '../../core/ui/first'
import { monthTitle, plus, week, weekday } from './hr'

interface Off { day: string; part: string; type: string | null; state: string }
interface Row { id: string; name: string; department: string | null; away: Off[] }
interface Calendar { people: Row[]; holidays: { date: string; name: string }[]; departments: { id: string; name: string }[]; awayLimit: number }
const month = ref(today().slice(0, 7))
const department = ref('')
const first = computed(() => `${month.value}-01`)
const days = computed(() => week(first.value, 31).filter((d) => d.startsWith(month.value)))
const move = (n: number) => (month.value = plus(n > 0 ? days.value.at(-1)! : first.value, n).slice(0, 7))
const { data, error } = useQuery({
  queryKey: computed(() => ['hr', 'calendar', month.value, department.value]),
  queryFn: () => get<Calendar>(`/api/hr/calendar?from=${first.value}&to=${days.value.at(-1)}${department.value ? `&department=${department.value}` : ''}`), placeholderData: (before) => before,
})
const holiday = (d: string) => data.value?.holidays.find((h) => h.date === d)?.name
const at = (r: Row, d: string) => r.away.filter((a) => a.day === d)
const count = (d: string) => (data.value?.people ?? []).filter((p) => at(p, d).length).length
const many = (d: string) => count(d) >= (data.value?.awayLimit ?? 99)
const parts: Record<string, string> = { FULL: '', FIRST: ', first half', SECOND: ', second half' }
const say = (a: Off) => `${a.type ?? 'Away'}${parts[a.part]}${a.state === 'WAITING' ? ', waiting' : ''}`
// On a phone the days with something to show, one under the other.
const list = computed(() => days.value.filter((d) => holiday(d) || count(d)))
const { shown, left, more } = useFirst(() => data.value?.people, 50, department)
</script>

<template>
  <PageHeader title="Team calendar">
    <select v-if="data?.departments.length" v-model="department" class="input w-auto max-w-48" aria-label="Department"><option value="">Everybody</option><option v-for="d in data.departments" :key="d.id" :value="d.id">{{ d.name }}</option></select>
    <div class="flex items-center gap-1">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Month before" @click="move(-1)" />
      <span class="min-w-32 text-center text-sm font-medium" aria-live="polite">{{ monthTitle(month) }}</span>
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Month after" @click="move(1)" />
    </div>
  </PageHeader>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-72 rounded-xl" aria-label="Loading" />
  <template v-else>
    <div class="panel hidden overflow-x-auto md:block" tabindex="0" role="region" aria-label="Who is away">
      <table class="w-full border-collapse text-xs">
        <thead>
          <tr class="border-b border-line bg-raised/50 text-quiet">
            <th scope="col" class="sticky left-0 z-10 min-w-36 bg-panel px-4 py-2 text-left font-medium">Name</th>
            <th v-for="d in days" :key="d" scope="col" class="min-w-7 border-l border-line py-1.5 text-center font-normal" :class="[holiday(d) && 'bg-brand/10', d === today() && 'text-brand']" :title="holiday(d)"><span class="block">{{ weekday(d).slice(0, 2) }}</span><span class="block font-semibold tabular-nums">{{ Number(d.slice(8)) }}</span></th>
          </tr>
        </thead>
        <tbody class="divide-y divide-line">
          <tr v-for="p in shown" :key="p.id">
            <th scope="row" class="sticky left-0 z-10 bg-panel px-4 py-2 text-left text-sm font-medium">{{ p.name }}</th>
            <td v-for="d in days" :key="d" class="h-9 border-l border-line p-0.5" :class="holiday(d) && 'bg-brand/10'">
              <span v-for="a in at(p, d)" :key="a.part" class="block h-6 rounded" :class="[a.state === 'WAITING' ? 'border border-dashed border-warning bg-warning/15' : 'bg-brand', a.part === 'FULL' ? 'w-full' : a.part === 'FIRST' ? 'w-1/2' : 'ml-auto w-1/2']" :title="`${p.name}, ${formatDate(d)}: ${say(a)}`"><span class="sr-only">{{ say(a) }}</span></span>
            </td>
          </tr>
        </tbody>
        <tfoot>
          <tr class="border-t border-line text-quiet"><th scope="row" class="sticky left-0 z-10 bg-panel px-4 py-2 text-left font-medium">Away</th><td v-for="d in days" :key="d" class="border-l border-line text-center tabular-nums" :class="many(d) && 'bg-warning/15 font-semibold text-ink'" :title="many(d) ? 'Many are away on this day' : undefined">{{ count(d) || '' }}</td></tr>
        </tfoot>
      </table>
      <ShowMore :left @more="more" />
    </div>
    <div class="space-y-3 md:hidden">
      <p v-if="!list.length" class="panel p-5 text-sm text-quiet">Nobody is away in this month.</p>
      <section v-for="d in list" :key="d" class="panel px-4 py-3 text-sm" :aria-label="formatDate(d)">
        <h2 class="flex flex-wrap items-center justify-between gap-2 font-semibold">{{ weekday(d, 'long') }}, {{ formatDate(d) }}<UBadge v-if="many(d)" color="warning" variant="subtle" class="rounded-full">Many away</UBadge></h2>
        <p v-if="holiday(d)" class="mt-1 text-brand">{{ holiday(d) }}</p>
        <ul class="mt-1 space-y-1"><template v-for="p in data.people" :key="p.id"><li v-for="a in at(p, d)" :key="a.part" class="flex justify-between gap-3"><span class="min-w-0 break-words">{{ p.name }}</span><span class="shrink-0 text-quiet">{{ say(a) }}</span></li></template></ul>
      </section>
    </div>
    <p class="mt-4 flex flex-wrap items-center gap-x-5 gap-y-2 text-xs text-quiet"><span class="flex items-center gap-1.5"><span class="h-3 w-5 rounded bg-brand" />Away</span><span class="flex items-center gap-1.5"><span class="h-3 w-5 rounded border border-dashed border-warning bg-warning/15" />Waiting for an answer</span><span class="flex items-center gap-1.5"><span class="h-3 w-5 rounded bg-brand/10" />Holiday</span><span>Marked when {{ data.awayLimit }} or more are away.</span></p>
  </template>
</template>

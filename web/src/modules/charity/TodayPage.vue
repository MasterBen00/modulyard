<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { formatDate, formatMoment, formatMoney } from '../../core/format'
import { listWith } from '../../core/records/address'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import GoalBar from './GoalBar.vue'
import { many, type Today } from './kit'

/** What came in, what waits for somebody, and who helps in the next days. */
const { data: t, error } = useQuery({ queryKey: ['charity', 'today'], queryFn: () => get<Today>('/api/charity/today'), refetchInterval: 60_000 })
</script>

<template>
  <PageHeader title="Charity today"><UButton v-if="can('charity.appeal.create')" color="neutral" variant="outline" icon="i-lucide-megaphone" to="/r/charity.appeal/new">New appeal</UButton><UButton v-if="t?.canTake" icon="i-lucide-hand-coins" to="/charity/take">Write down gifts</UButton></PageHeader>
  <p v-if="error && !t" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!t" class="h-96 rounded-xl" aria-label="Loading" />
  <div v-else class="space-y-5 text-sm">
    <dl v-if="t.month !== null" class="grid grid-cols-1 gap-4 sm:grid-cols-3">
      <div class="panel p-4"><dt class="text-quiet">Money this month</dt><dd class="mt-1 text-2xl font-semibold tabular-nums">{{ formatMoney(t.month) }}</dd><dd class="text-quiet">{{ formatMoney(t.lastYear) }} by this day a year ago</dd></div>
      <div class="panel p-4"><dt class="text-quiet">Regular gifts</dt><dd class="mt-1 text-2xl font-semibold tabular-nums">{{ formatMoney(t.regular) }}</dd><dd class="text-quiet">each month</dd></div>
      <div class="panel p-4"><dt class="text-quiet">Givers</dt><dd class="mt-1 text-2xl font-semibold tabular-nums">{{ t.givers }}</dd><dd class="text-quiet">in the last twelve months</dd></div>
    </dl>
    <div class="grid grid-cols-1 items-start gap-5 lg:grid-cols-2">
      <section v-if="t.todo.length || t.thank.length" class="panel p-4 lg:col-span-2" aria-label="To do"><h2 class="text-base font-semibold">To do</h2>
        <ul v-if="t.todo.length" class="mt-2 flex flex-wrap gap-2"><li v-for="x in t.todo" :key="x.title"><RouterLink :to="listWith(x.type, [{ field: x.field, operator: x.operator, value: x.value ?? '' }])" class="inline-flex min-h-9 items-center gap-2 rounded-full border border-line px-3.5 hover:border-brand"><b class="tabular-nums">{{ x.count }}</b>{{ x.title }}</RouterLink></li></ul>
        <div v-if="t.thank.length" class="mt-4"><h3 class="font-medium">Say thank you</h3><ul class="mt-1 grid grid-cols-1 gap-x-8 sm:grid-cols-2"><li v-for="g in t.thank" :key="g.id" class="flex justify-between gap-3 border-b border-line py-2"><RouterLink :to="`/r/charity.gift/${g.id}`" class="link min-w-0 break-words">{{ g.name }}</RouterLink><span class="shrink-0 tabular-nums">{{ formatMoney(g.amount) }}</span></li></ul></div></section>
      <section class="panel p-4" aria-label="Open appeals"><h2 class="text-base font-semibold">Open appeals</h2><p v-if="!t.appeals.length" class="mt-2 text-quiet">None. An appeal says what you collect for, and has a page where people give.</p>
        <ul v-else class="mt-2 divide-y divide-line"><li v-for="a in t.appeals" :key="a.id" class="py-3"><p class="mb-1 flex justify-between gap-3"><RouterLink :to="`/r/charity.appeal/${a.id}`" class="link min-w-0 font-medium break-words">{{ a.name }}</RouterLink><span v-if="a.endsOn" class="shrink-0 text-quiet">until {{ formatDate(a.endsOn) }}</span></p><GoalBar :raised="a.raised" :goal="a.goal" /></li></ul></section>
      <section v-if="can('charity.shift.view')" class="panel p-4" aria-label="Who helps next"><div class="flex items-baseline justify-between gap-3"><h2 class="text-base font-semibold">Who helps next</h2><RouterLink v-if="can('charity.shift.create')" to="/r/charity.shift/new" class="link">Plan a time</RouterLink></div><p v-if="!t.shifts.length" class="mt-2 text-quiet">Nothing is planned for the next two weeks.</p>
        <ul v-else class="mt-2 divide-y divide-line"><li v-for="s in t.shifts" :key="s.id" class="flex justify-between gap-3 py-2.5"><span class="min-w-0"><RouterLink :to="`/r/charity.shift/${s.id}`" class="link font-medium break-words">{{ s.name }}</RouterLink><span class="block text-quiet">{{ formatMoment(s.startsAt) }}{{ s.place ? `, ${s.place}` : '' }}</span></span><span class="shrink-0" :class="s.coming < s.needed && 'font-medium text-warning'">{{ s.coming }} of {{ s.needed }}</span></li></ul></section>
      <section v-if="t.funds.length" class="panel overflow-x-auto p-4 lg:col-span-2" aria-label="Funds"><h2 class="text-base font-semibold">Funds</h2><table class="mt-2 w-full"><thead class="text-left text-quiet"><tr><th scope="col" class="py-1.5 pr-3 font-normal">Fund</th><th scope="col" class="px-3 text-right font-normal">Came in</th><th scope="col" class="px-3 text-right font-normal">Went out</th><th scope="col" class="pl-3 text-right font-normal">Left</th></tr></thead>
        <tbody class="divide-y divide-line"><tr v-for="f in t.funds" :key="f.id"><td class="py-2 pr-3"><RouterLink :to="`/r/charity.fund/${f.id}`" class="link">{{ f.name }}</RouterLink><span v-if="f.restricted" class="block text-quiet">only for its purpose</span></td><td class="px-3 text-right tabular-nums">{{ formatMoney(f.in) }}</td><td class="px-3 text-right tabular-nums">{{ formatMoney(f.out) }}</td><td class="pl-3 text-right font-medium tabular-nums" :class="Number(f.left) < 0 && 'text-bad'">{{ formatMoney(f.left) }}</td></tr></tbody></table></section>
    </div>
    <p v-if="!t.appeals.length && !t.funds.length" class="text-quiet">{{ many(t.givers, 'giver') }} so far.</p>
  </div>
</template>

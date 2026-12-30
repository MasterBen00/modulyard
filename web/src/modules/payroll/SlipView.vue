<script setup lang="ts">
import { computed } from 'vue'
import { formatDate, formatMoney } from '../../core/format'
import { clock, range, short, wageKinds, words, type Slip } from './payroll'

const props = defineProps<{ slip: Slip }>()
const money = (n: string) => formatMoney(n)
const groups = computed(() => [
  { title: 'Earnings', lines: props.slip.lines.filter((l) => l.kind === 'EARNING'), total: props.slip.sums.earnings, more: props.slip.sums.paidBack },
  { title: 'Deductions', lines: props.slip.lines.filter((l) => l.kind === 'DEDUCTION'), total: props.slip.sums.deductions, more: '0' },
  { title: 'Paid by the employer, not part of net pay', lines: props.slip.lines.filter((l) => l.kind === 'EMPLOYER'), total: props.slip.sums.employer, more: '0' },
].filter((g) => g.lines.length))
const steps = computed(() => props.slip.lines.filter((l) => l.kind === 'STEP'))
/** What people ask about most, in the order of a month. */
const shown = ['days', 'planned_days', 'worked_days', 'worked_hours', 'overtime_hours', 'paid_leave', 'unpaid_leave', 'absent_days', 'holidays', 'late_minutes']
const titles: Record<string, string> = { days: 'Calendar days', planned_days: 'Days planned', worked_days: 'Days worked', worked_hours: 'Hours worked', overtime_hours: 'Overtime hours', paid_leave: 'Paid leave', unpaid_leave: 'Unpaid leave', absent_days: 'Absent', holidays: 'Holidays', late_minutes: 'Late minutes' }
const facts = computed(() => [['Staff number', props.slip.person.code], ['Position', props.slip.person.position], ['Department', props.slip.person.department], ['Period', range(props.slip.from, props.slip.to)], ['Joined on', formatDate(props.slip.person.joinedOn)], ['Last day', formatDate(props.slip.person.leftOn)]].filter(([, v]) => v))
</script>

<template>
  <div class="space-y-6">
    <section class="panel p-5" aria-label="About">
      <div class="flex flex-wrap items-end justify-between gap-4">
        <div><p class="text-sm text-quiet">Net pay</p><p class="text-3xl font-semibold tracking-tight tabular-nums" data-testid="net">{{ formatMoney(slip.sums.net, slip.currency) }}</p></div>
        <dl class="grid grid-cols-2 gap-x-6 gap-y-2 text-sm sm:grid-cols-3"><div v-for="[title, value] in facts" :key="title!"><dt class="text-quiet">{{ title }}</dt><dd class="break-words">{{ value }}</dd></div></dl>
      </div>
    </section>
    <section v-for="g in groups" :key="g.title" class="panel" :aria-label="g.title">
      <h2 class="border-b border-line px-5 py-3 font-semibold">{{ g.title }}</h2>
      <ul class="divide-y divide-line text-sm">
        <li v-for="(l, i) in g.lines" :key="i">
          <details class="group">
            <summary class="flex list-none items-center gap-2 px-5 py-3 hover:bg-raised/50 [&::-webkit-details-marker]:hidden">
              <UIcon name="i-lucide-chevron-right" class="size-4 shrink-0 text-quiet transition-transform group-open:rotate-90" aria-hidden="true" />
              <span class="min-w-0 flex-1 break-words">{{ l.title }}</span><span class="shrink-0 font-medium tabular-nums">{{ money(l.amount) }}</span>
            </summary>
            <div class="space-y-4 border-t border-line bg-raised/40 px-5 py-4 sm:pl-11">
              <div v-for="(w, k) in l.why" :key="k" class="space-y-1.5">
                <p v-if="w.from && l.why.length > 1" class="font-medium">{{ range(w.from, w.to ?? w.from) }}: {{ money(w.amount) }}</p>
                <p class="break-words"><code class="text-[13px]">{{ w.formula }}</code></p>
                <ul v-if="Object.keys(w.uses).length" class="flex flex-wrap gap-x-4 gap-y-1 text-quiet"><li v-for="(n, name) in w.uses" :key="name">{{ words(String(name)) }} <span class="text-ink tabular-nums">{{ short(n) }}</span></li></ul>
                <p v-if="w.since" class="text-quiet">Rule from {{ formatDate(w.since) }}</p>
                <p v-for="r in w.rates" :key="r.name" class="break-words text-quiet">{{ r.name }}: {{ short(r.value) }} from {{ formatDate(r.since) }}. {{ r.source }}</p>
                <p v-if="w.source" class="break-words text-quiet">{{ w.source }}</p>
              </div>
            </div>
          </details>
        </li>
      </ul>
      <p class="flex justify-between gap-3 border-t border-line px-5 py-3 text-sm font-semibold"><span>Total</span><span class="tabular-nums">{{ money(String(Number(g.more) ? Number(g.total) + Number(g.more) : g.total)) }}</span></p>
    </section>
    <section v-if="slip.parts.length" class="panel p-5 text-sm" aria-label="Days and hours">
      <h2 class="font-semibold">Days and hours</h2>
      <div v-for="p in slip.parts" :key="p.from" class="mt-3 border-t border-line pt-3 first-of-type:border-0 first-of-type:pt-0">
        <p class="font-medium">{{ range(p.from, p.to) }}: {{ formatMoney(p.amount, slip.currency) }} {{ wageKinds[p.wageKind] }}</p>
        <p class="text-quiet">By "{{ p.structureName }}", in use from {{ formatDate(p.since) }}</p>
        <dl class="mt-2 grid grid-cols-2 gap-x-6 gap-y-1.5 sm:grid-cols-3"><div v-for="name in shown.filter((n) => Number(p.values[n]))" :key="name" class="flex justify-between gap-2"><dt class="text-quiet">{{ titles[name] }}</dt><dd class="tabular-nums">{{ name.endsWith('_hours') ? clock(p.values[name]!) : short(p.values[name]!) }}</dd></div></dl>
      </div>
      <details v-if="steps.length" class="mt-4 border-t border-line pt-3"><summary class="font-medium">Amounts in between</summary><ul class="mt-2 space-y-1.5"><li v-for="(l, i) in steps" :key="i" class="flex justify-between gap-3"><span class="min-w-0 break-words">{{ l.title }} <span class="text-quiet">({{ l.why[0]?.formula }})</span></span><span class="shrink-0 tabular-nums">{{ short(l.amount) }}</span></li></ul></details>
    </section>
    <section v-if="slip.tax" class="panel p-5 text-sm" aria-label="Income tax">
      <h2 class="font-semibold">How the income tax was worked out</h2>
      <p class="mt-1 text-quiet">{{ slip.tax.rule }}, for {{ range(slip.tax.yearFrom, slip.tax.yearTo) }}. Group: {{ slip.tax.group }}.</p>
      <p v-if="slip.tax.exempt" class="mt-2">A certificate says that nothing is withheld.</p>
      <dl class="mt-3 divide-y divide-line [&>div]:flex [&>div]:justify-between [&>div]:gap-3 [&>div]:py-1.5 [&_dd]:shrink-0 [&_dd]:tabular-nums">
        <div><dt>Taxable pay before</dt><dd>{{ money(slip.tax.paidBefore) }}</dd></div>
        <div><dt>Taxable pay now</dt><dd>{{ money(slip.tax.now) }}</dd></div>
        <div><dt>Expected for the rest of the year</dt><dd>{{ money(slip.tax.expected) }}</dd></div>
        <div v-if="Number(slip.tax.year.exempt)"><dt>Part of pay without tax</dt><dd>−{{ money(slip.tax.year.exempt) }}</dd></div>
        <div class="font-medium"><dt>Taxable income of the year</dt><dd>{{ money(slip.tax.year.taxable) }}</dd></div>
        <div><dt>The first {{ money(slip.tax.year.free) }}</dt><dd>0%</dd></div>
        <div v-for="(b, i) in slip.tax.year.bands" :key="i"><dt>The next {{ money(b.income) }} at {{ short(b.percent) }}%</dt><dd>{{ money(b.tax) }}</dd></div>
        <div v-if="Number(slip.tax.year.rebate)"><dt>Rebate for investments</dt><dd>−{{ money(slip.tax.year.rebate) }}</dd></div>
        <div v-if="Number(slip.tax.year.minimum) && Number(slip.tax.year.tax) === Number(slip.tax.year.minimum)"><dt>The lowest tax there is</dt><dd>{{ money(slip.tax.year.minimum) }}</dd></div>
        <div class="font-medium"><dt>Tax for the year</dt><dd>{{ money(slip.tax.year.tax) }}</dd></div>
        <div><dt>Withheld before</dt><dd>{{ money(slip.tax.withheldBefore) }}</dd></div>
        <div v-if="slip.tax.without != null"><dt>Tax for the year without this extra pay</dt><dd>{{ money(slip.tax.without) }}</dd></div>
        <div v-if="slip.tax.without != null" class="font-medium"><dt>Tax on this extra pay</dt><dd>{{ money(slip.tax.amount) }}</dd></div>
        <div v-else class="font-medium"><dt>Now, with {{ slip.tax.paysLeft }} {{ slip.tax.paysLeft === 1 ? 'pay' : 'pays' }} left in the tax year</dt><dd>{{ money(slip.tax.amount) }}</dd></div>
      </dl>
      <p v-if="slip.tax.source" class="mt-3 break-words text-quiet">{{ slip.tax.source }}</p>
    </section>
  </div>
</template>

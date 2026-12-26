<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'
import { formatMoment, formatMoney, formatNumber } from '../../core/format'
import type { One } from '../../core/records/types'
import PageHeader from '../../core/ui/PageHeader.vue'
import { campaignQuery, percent, type Counts } from './results'

interface Person { contact: string; name: string; email: string | null; included: boolean; reason: string; detail: string; letter: string | null; state: string | null; note: string | null; sentAt: string | null; opened: boolean; clicked: boolean; replied: boolean; left: boolean; bounced: boolean; complained: boolean }
const id = useRoute().params.id as string
const { data: one } = useQuery({ queryKey: ['record', 'marketing.campaign', id], queryFn: () => get<One>(`/api/records/marketing.campaign/${id}`) })
const { data, error } = useQuery(campaignQuery(id))
const show = ref('')
const search = ref('')
const page = ref(0)
watch([show, search], () => { page.value = 0 })
const { data: people, error: peopleError } = useQuery({
  queryKey: computed(() => ['marketing-people', id, show.value, search.value, page.value]), placeholderData: keepPreviousData,
  queryFn: () => get<{ rows: Person[]; total: number }>(`/api/m/marketing/campaigns/${id}/people?show=${show.value}&search=${encodeURIComponent(search.value)}&page=${page.value}`),
})
const choices = [['', 'Everybody'], ['SENT', 'Got it'], ['CLICKED', 'Clicked'], ['REPLIED', 'Replied'], ['UNSUBSCRIBED', 'Left because of it'], ['BOUNCED', 'Came back'], ['COMPLAINED', 'Marked as spam'], ['WAITING', 'Still waiting'], ['NOT_SENT', 'Chosen, but not sent'], ['OUT', 'Left out']]
const tiles = (a: Counts) => [
  { title: 'Delivered', value: a.delivered, about: `of ${formatNumber(a.sent)} sent` }, { title: 'Clicked', value: a.clicked, about: percent(a.clicked, a.delivered) || 'people' },
  { title: 'Replied', value: a.replied, about: percent(a.replied, a.delivered) || 'people' }, { title: 'Left', value: a.left, about: percent(a.left, a.delivered) || 'people' },
  { title: 'Came back', value: a.bounced, about: percent(a.bounced, a.sent) || 'mails' }, { title: 'Marked as spam', value: a.complained, about: percent(a.complained, a.delivered) || 'people' },
]
const states: Record<string, string> = { HELD: 'Waits for the test', WAITING: 'Waiting', SENDING: 'Being sent', SENT: 'Sent', SKIPPED: 'Not sent', FAILED: 'Refused', UNSURE: 'Not sure' }
const happened = (p: Person) => [p.clicked ? 'Clicked' : p.opened && !p.replied && 'Probably opened', p.replied && 'Replied', p.left && 'Left', p.bounced && 'Came back', p.complained && 'Marked as spam'].filter(Boolean).join(', ')
</script>

<template>
  <PageHeader title="Results" :note="data?.audience ? `Sent to ${data.audience}` : undefined" :back="{ to: `/r/marketing.campaign/${id}`, title: String(one?.record.values.name ?? 'Campaign') }" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-72 w-full rounded-xl" aria-label="Loading" />
  <div v-else class="space-y-6">
    <dl class="grid grid-cols-2 gap-3 sm:grid-cols-3 xl:grid-cols-6"><div v-for="t in tiles(data.all)" :key="t.title" class="panel p-4"><dt class="text-sm text-quiet">{{ t.title }}</dt><dd class="mt-1 text-2xl font-semibold tabular-nums">{{ formatNumber(t.value) }}</dd><dd class="text-sm text-quiet">{{ t.about }}</dd></div></dl>
    <p class="text-sm text-quiet">About {{ formatNumber(data.all.opened) }} {{ data.all.opened === 1 ? 'person' : 'people' }} opened it. This is only an estimate: many mail programs load pictures by themselves, and others never do.<template v-if="data.all.unsure"> For {{ formatNumber(data.all.unsure) }} the sending was cut off, so nobody knows if it arrived. They are not mailed again.</template></p>

    <div class="grid grid-cols-1 items-start gap-6 lg:grid-cols-2">
      <section v-if="data.versions.length > 1" class="panel overflow-hidden" aria-label="Versions">
        <h2 class="p-4 pb-3 font-semibold">Two versions</h2>
        <div class="overflow-x-auto"><table class="table"><thead><tr><th>Version</th><th class="text-right">Delivered</th><th class="text-right">Clicked</th><th class="text-right">Replied</th><th class="text-right">Left</th></tr></thead>
          <tbody><tr v-for="v in data.versions" :key="v.letter!"><td class="min-w-40"><span class="font-medium">{{ v.letter }}</span><UBadge v-if="data.winner === v.letter" class="ml-2 rounded-full" variant="subtle">Winner</UBadge><span class="block break-words text-quiet">{{ data.subjects[v.letter!] }}</span></td><td class="text-right tabular-nums">{{ formatNumber(v.delivered) }}</td><td class="text-right tabular-nums">{{ formatNumber(v.clicked) }}<span class="block text-quiet">{{ percent(v.clicked, v.delivered) }}</span></td><td class="text-right tabular-nums">{{ formatNumber(v.replied) }}</td><td class="text-right tabular-nums">{{ formatNumber(v.left) }}</td></tr></tbody></table></div>
      </section>
      <section class="panel overflow-hidden" aria-label="Links">
        <h2 class="p-4 pb-3 font-semibold">Links</h2>
        <p v-if="!data.links.length" class="px-4 pb-4 text-sm text-quiet">This mail has no links.</p>
        <ul v-else class="divide-y divide-line border-t border-line text-sm"><li v-for="l in data.links" :key="l.id" class="flex items-start justify-between gap-4 px-4 py-3"><span class="min-w-0 break-all"><span v-if="data.versions.length > 1" class="text-quiet">{{ l.letter }}: </span>{{ l.url }}</span><span class="shrink-0 text-right tabular-nums">{{ formatNumber(l.people) }} {{ l.people === 1 ? 'person' : 'people' }}<span v-if="l.programs" class="block text-quiet">{{ formatNumber(l.programs) }} not counted</span></span></li></ul>
        <p v-if="data.links.length" class="border-t border-line px-4 py-3 text-sm text-quiet">Not counted: programs that check links, and the same person pressing again.</p>
      </section>
      <section class="panel p-4 text-sm" aria-label="Cost and income">
        <h2 class="mb-3 font-semibold">What it brought</h2>
        <dl class="space-y-1.5">
          <div class="flex justify-between gap-3"><dt class="text-quiet">Form answers</dt><dd class="tabular-nums">{{ formatNumber(data.answers) }}</dd></div>
          <div v-if="data.leads" class="flex justify-between gap-3"><dt class="text-quiet">Leads</dt><dd class="tabular-nums">{{ formatNumber(data.leads) }}</dd></div>
          <div class="flex justify-between gap-3"><dt class="text-quiet">Cost</dt><dd class="tabular-nums">{{ data.cost === null ? 'Not filled in' : formatMoney(data.cost) }}</dd></div>
          <div v-if="data.income !== null" class="flex justify-between gap-3"><dt class="text-quiet">Income</dt><dd class="tabular-nums">{{ formatMoney(data.income) }}</dd></div>
        </dl>
        <p class="mt-3 text-quiet">{{ data.incomeAbout }}</p>
      </section>
    </div>

    <section class="panel overflow-hidden" aria-label="Who and why">
      <div class="flex flex-wrap items-end justify-between gap-3 p-4"><div><h2 class="font-semibold">Who and why</h2><p class="text-sm text-quiet">Everybody in the audience, as it was worked out {{ data.startedAt ? `on ${formatMoment(data.startedAt)}` : '' }}. {{ formatNumber(data.leftOut) }} were left out.</p></div>
        <div class="flex w-full flex-wrap gap-2 sm:w-auto"><input v-model.lazy="search" type="search" class="input min-w-0 flex-1 sm:w-48" placeholder="Name or email" aria-label="Search people" /><select v-model="show" class="input min-w-0 flex-1 sm:w-48" aria-label="Show"><option v-for="[value, title] in choices" :key="value" :value>{{ title }}</option></select></div></div>
      <p v-if="peopleError" role="alert" class="border-t border-line p-4 text-sm text-bad">{{ peopleError.message }}</p>
      <template v-else-if="people">
        <p v-if="!people.rows.length" class="border-t border-line p-4 text-sm text-quiet">Nobody here.</p>
        <ul v-else class="divide-y divide-line border-t border-line text-sm">
          <li v-for="p in people.rows" :key="p.contact" class="grid gap-x-6 gap-y-1 px-4 py-3 md:grid-cols-[minmax(0,1fr)_minmax(0,2fr)_minmax(0,1fr)]">
            <div class="min-w-0"><RouterLink :to="`/r/contacts.contact/${p.contact}`" class="link break-words">{{ p.name }}</RouterLink><span class="block break-all text-quiet">{{ p.email }}</span></div>
            <div class="min-w-0 break-words"><span v-if="!p.included" class="font-medium">Left out. </span>{{ p.detail }}</div>
            <div class="min-w-0 break-words md:text-right"><template v-if="p.state"><span class="font-medium">{{ states[p.state] }}</span><span v-if="p.letter && data.versions.length > 1" class="text-quiet"> · {{ p.letter }}</span><span v-if="p.sentAt" class="block text-quiet">{{ formatMoment(p.sentAt) }}</span><span v-if="p.note" class="block text-quiet">{{ p.note }}</span><span v-if="happened(p)" class="block">{{ happened(p) }}</span></template></div>
          </li>
        </ul>
        <div v-if="people.total > 50" class="flex items-center justify-between gap-3 border-t border-line p-3 text-sm"><span class="text-quiet">{{ page * 50 + 1 }} to {{ Math.min((page + 1) * 50, people.total) }} of {{ formatNumber(people.total) }}</span><span class="flex gap-2"><UButton size="sm" color="neutral" variant="outline" :disabled="!page" @click="page--">Back</UButton><UButton size="sm" color="neutral" variant="outline" :disabled="(page + 1) * 50 >= people.total" @click="page++">Next</UButton></span></div>
      </template>
    </section>
  </div>
</template>

<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, remove } from '../../core/api'
import { formatDate, formatMoment } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { newWith } from '../../core/records/types'
import { can } from '../../core/session'
import FileButton from '../../core/ui/FileButton.vue'
import { attempt } from '../../core/ui/toast'
import { opinions, useRefresh, type SentFile } from './hr'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Details { files: SentFile[]; talks: { id: string; interviewer: string; startsAt: string; score: number | null; opinion: string | null; reason: string | null }[]; offers: { id: string; state: string; startsOn: string }[] }
const refresh = useRefresh()
const base = `/api/hr/applicants/${props.record.id}`
const { data } = useQuery({ queryKey: computed(() => ['hr', 'applicant', props.record.id, props.record.version]), queryFn: () => get<Details>(base) })
const change = can('hr.applicant.edit')
const average = computed(() => { const s = data.value?.talks.flatMap((t) => t.score ?? []) ?? []; return s.length ? (s.reduce((a, b) => a + b, 0) / s.length).toFixed(1) : null })
const states: Record<string, string> = { DRAFT: 'Draft', SENT: 'Sent', ACCEPTED: 'Accepted', DECLINED: 'Declined', TAKEN_BACK: 'Taken back' }
const busy = ref(false)
async function add(event: Event) {
  const input = event.target as HTMLInputElement
  busy.value = true
  for (const file of input.files ?? []) {
    const form = new FormData()
    form.append('file', file)
    await attempt(() => post(`${base}/files`, form), `${file.name} added`)
  }
  input.value = ''
  busy.value = false
  await refresh()
}
async function drop(f: SentFile) { if (await attempt(() => remove(`${base}/files/${f.id}`), 'Removed')) await refresh() }
</script>

<template>
  <section class="panel p-5 text-sm" aria-label="CV and files">
    <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">CV and files</h2><FileButton v-if="change" label="Add files" icon="i-lucide-paperclip" accept="application/pdf,image/jpeg,image/png,image/webp" multiple :busy @change="add" /></div>
    <p v-if="data && !data.files.length" class="mt-3 text-quiet">No files yet.</p>
    <ul class="mt-3 divide-y divide-line">
      <li v-for="f in data?.files" :key="f.id" class="flex items-center gap-3 py-2">
        <UIcon name="i-lucide-file-text" class="size-4 shrink-0 text-quiet" /><a :href="`${base}/files/${f.id}`" target="_blank" class="link min-w-0 flex-1 break-words">{{ f.name }}</a>
        <UButton v-if="change" color="neutral" variant="ghost" icon="i-lucide-trash-2" :aria-label="`Remove ${f.name}`" @click="drop(f)" />
      </li>
    </ul>
  </section>
  <section class="panel p-5 text-sm" aria-label="Talks">
    <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Talks</h2><UButton v-if="can('hr.interview.create') && ['NEW', 'TALKS', 'OFFER'].includes(record.values.state as string)" :to="newWith('hr.interview', { applicantId: record.id }, { applicantId: String(record.values.name) })" size="sm" color="neutral" variant="outline" icon="i-lucide-calendar-plus">Plan one</UButton></div>
    <p v-if="average" class="mt-2">Average score <strong class="tabular-nums">{{ average }}</strong> of 5</p>
    <p v-if="data && !data.talks.length" class="mt-3 text-quiet">Nobody has talked to them yet.</p>
    <ul class="mt-3 divide-y divide-line">
      <li v-for="t in data?.talks" :key="t.id" class="py-3">
        <RouterLink :to="`/r/hr.interview/${t.id}`" class="link">{{ formatMoment(t.startsAt) }}</RouterLink> with {{ t.interviewer }}
        <p v-if="t.opinion" class="mt-1"><strong>{{ t.score }} of 5, {{ opinions[t.opinion] }}</strong></p><p v-else class="mt-1 text-quiet">No answer yet</p>
        <p v-if="t.reason" class="mt-1 whitespace-pre-line break-words text-quiet">{{ t.reason }}</p>
      </li>
    </ul>
    <template v-if="data?.offers.length"><h3 class="mt-4 font-semibold">Offers</h3><ul class="mt-2 space-y-1"><li v-for="o in data.offers" :key="o.id"><RouterLink :to="`/r/hr.offer/${o.id}`" class="link">From {{ formatDate(o.startsOn) }}</RouterLink>, {{ states[o.state] }}</li></ul></template>
  </section>
</template>

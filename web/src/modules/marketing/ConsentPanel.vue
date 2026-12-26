<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get, put } from '../../core/api'
import { formatMoment } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { attempt } from '../../core/ui/toast'

interface View { events: { what: string; how: string | null; wording: string | null; source: string | null; person: string | null; campaign: string | null; at: string }[]; topics: { id: string; name: string; on: boolean }[] }
const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const path = `/api/m/marketing/consents/${props.record.id}`
const key = computed(() => ['marketing-consent', props.record.id, props.record.version])
const { data } = useQuery({ queryKey: key, queryFn: () => get<View>(path) })
const titles: Record<string, string> = { ASKED: 'Asked to confirm by email', GAVE: 'Said yes', LEFT: 'Left', TOPICS: 'Changed the topics', BOUNCED: 'Blocked, as mail came back', COMPLAINED: 'Blocked, as they marked mail as spam', UNBLOCKED: 'Allowed again to try this address' }
const hows: Record<string, string> = { FORM: 'with a form, confirmed by email', PAGE: 'on their own page', WRITTEN: 'in writing', SPOKEN: 'spoken', OTHER_SYSTEM: 'in another system' }
async function off(topic: string) {
  if (await attempt(() => put(`${path}/topics`, { off: data.value!.topics.filter((t) => !t.on || t.id === topic).map((t) => t.id) }), 'Saved')) await client.invalidateQueries({ queryKey: ['marketing-consent', props.record.id] })
}
</script>

<template>
  <section v-if="data?.topics.length && record.values.state !== 'LEFT'" class="panel space-y-3 p-4 text-sm" aria-label="Topics">
    <h2 class="font-semibold">Topics</h2>
    <ul class="space-y-2"><li v-for="t in data.topics" :key="t.id" class="flex items-center justify-between gap-3"><span class="min-w-0 break-words">{{ t.name }}</span><UButton v-if="t.on && type.canEdit && !record.archived" size="xs" color="neutral" variant="outline" :aria-label="`Switch off ${t.name}`" @click="off(t.id)">Switch off</UButton><span v-else class="text-quiet">{{ t.on ? 'Wants this' : 'Does not want this' }}</span></li></ul>
    <p class="text-quiet">Only the person can switch a topic on again, on the page that every mail links to.</p>
  </section>
  <section v-if="data" class="panel space-y-3 p-4 text-sm" aria-label="Proof">
    <h2 class="font-semibold">Proof</h2>
    <ol class="space-y-3"><li v-for="(e, i) in data.events" :key="i"><p><span class="font-medium">{{ titles[e.what] }}</span><span v-if="e.how && hows[e.how]">, {{ hows[e.how] }}</span></p><p v-if="e.wording" class="break-words">{{ e.what === 'TOPICS' ? e.wording : `"${e.wording}"` }}</p><p class="text-quiet">{{ [formatMoment(e.at), e.source, e.campaign && `Campaign ${e.campaign}`, e.person && !['PAGE', 'FORM'].includes(e.how ?? '') && `Written down by ${e.person}`].filter(Boolean).join(' · ') }}</p></li></ol>
  </section>
</template>

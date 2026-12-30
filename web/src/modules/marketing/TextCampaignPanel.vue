<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatMoment, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'

/** What people read, what it counts for, and who gets it or why not. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface View { example: string; length: number; parts: number; ready: boolean; problem: string | null; people: Record<string, number> | null; lines: { contact: string; name: string; phone: string | null; state: string; note: string; sentAt: string | null }[] }
const sending = computed(() => props.record.values.state === 'SENDING')
const { data, error } = useQuery({ queryKey: computed(() => ['marketing-text', props.record.id, props.record.version]), queryFn: () => get<View>(`/api/m/marketing/text-campaigns/${props.record.id}`), refetchInterval: () => (sending.value ? 10_000 : false) })
const words: Record<string, string> = { WAITING: 'Waiting', SENT: 'Handed to the service', SKIPPED: 'Not sent', LEFT_OUT: 'Left out' }
const counts = computed(() => ['WAITING', 'SENT', 'SKIPPED', 'LEFT_OUT'].filter((k) => data.value?.people?.[k]).map((k) => ({ title: k === 'WAITING' && props.record.values.state === 'DRAFT' ? 'Would get it now' : words[k]!, count: data.value!.people![k]! })))
</script>

<template>
  <p v-if="error" role="alert" class="panel p-4 text-sm text-bad">{{ error.message }}</p>
  <template v-else-if="data">
    <section class="panel p-4 text-sm" aria-label="The text">
      <h2 class="font-semibold">What people read</h2>
      <p class="mt-3 rounded-2xl rounded-bl-sm bg-raised px-4 py-3 break-words whitespace-pre-wrap">{{ data.example }}</p>
      <p class="mt-2 text-quiet">{{ formatNumber(data.length) }} characters, which the service counts as {{ data.parts === 1 ? 'one text' : `${data.parts} texts` }} for each person.</p>
      <p v-if="data.problem" class="mt-3 flex items-start gap-1.5"><UIcon name="i-lucide-triangle-alert" class="mt-0.5 size-4 shrink-0 text-warning" />{{ data.problem }}</p>
    </section>
    <section v-if="data.people" class="panel p-4 text-sm" aria-label="Who gets it">
      <h2 class="font-semibold">Who gets it</h2>
      <dl class="mt-2 space-y-1"><div v-for="c in counts" :key="c.title" class="flex justify-between gap-3"><dt>{{ c.title }}</dt><dd class="tabular-nums">{{ formatNumber(c.count) }}</dd></div></dl>
      <p v-if="!counts.length" class="mt-2 text-quiet">Nobody is in the audience.</p>
      <ul v-if="data.lines.length" class="mt-3 max-h-80 divide-y divide-line overflow-y-auto border-t border-line"><li v-for="l in data.lines" :key="l.contact" class="py-2"><div class="flex justify-between gap-3"><RouterLink class="link min-w-0 truncate" :to="`/r/contacts.contact/${l.contact}`">{{ l.name }}</RouterLink><span class="shrink-0 text-quiet">{{ words[l.state] }}</span></div><p class="text-xs text-quiet">{{ l.sentAt ? `${formatMoment(l.sentAt)}. ` : '' }}{{ l.note }}</p></li></ul>
    </section>
  </template>
</template>

<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get, put, remove } from '../../core/api'
import { formatMoment } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { attempt } from '../../core/ui/toast'
import { SHARES } from './mail'

/** The words of an email that came from a colleague's own mailbox, as far as they share them. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Mail { mine: boolean; share: string; sent: boolean; address: string; subject: string | null; text: string | null; files: string[]; at: string }
const { data, refetch } = useQuery({ queryKey: computed(() => ['crm', 'own-mail', props.record.id]), queryFn: () => get<Mail>(`/api/crm/own-mail/${props.record.id}`), enabled: () => props.record.values.kind === 'EMAIL', retry: false })
const share = async (event: Event) => { await attempt(() => put(`/api/crm/own-mail/${props.record.id}`, { share: (event.target as HTMLSelectElement).value }), 'Saved'); await refetch() }
const forget = async () => { if (confirm('Take the words of this email out for good? The email in your mailbox stays.') && (await attempt(() => remove(`/api/crm/own-mail/${props.record.id}`), 'The words are gone'))) await refetch() }
</script>

<template>
  <section v-if="data" class="panel space-y-3 p-4 text-sm" aria-label="Email">
    <h2 class="font-semibold break-words">{{ data.subject ?? 'Email' }}</h2>
    <p class="break-words text-quiet">{{ data.sent ? 'To' : 'From' }} {{ data.address }}, {{ formatMoment(data.at) }}</p>
    <p v-if="data.text" class="max-h-96 overflow-y-auto break-words whitespace-pre-wrap">{{ data.text }}</p>
    <p v-else class="text-quiet">{{ data.mine ? 'There are no words here.' : 'Your colleague keeps the words of this email private.' }}</p>
    <p v-if="data.files.length" class="break-words text-quiet">Attached: {{ data.files.join(', ') }}</p>
    <div v-if="data.mine" class="space-y-3 border-t border-line pt-3">
      <label class="block"><span class="mb-1.5 block font-medium">Colleagues see</span><select class="input" aria-label="Colleagues see" :value="data.share" @change="share"><option v-for="s in SHARES" :key="s.key" :value="s.key">{{ s.title }}</option></select></label>
      <UButton v-if="data.text || data.subject" size="sm" color="neutral" variant="outline" @click="forget">Take the words out</UButton>
    </div>
  </section>
</template>

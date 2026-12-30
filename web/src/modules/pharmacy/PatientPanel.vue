<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { get, post } from '../../core/api'
import { formatDate, formatMoment } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'
import { STATES, type Before } from './kit'

/** What a patient takes now, what was handed out, and the address of their page. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const path = `/api/pharmacy/patients/${props.record.id}`
const { data: p } = useQuery({ queryKey: ['side', 'pharmacy.patient', props.record.id], queryFn: () => get<{ address: string; seenAt: string | null; takes: { name: string; dose: string; since: string; until: string; prescription: string }[]; fills: Before[] }>(path) })
const copy = () => attempt(() => navigator.clipboard.writeText(p.value!.address), 'Copied')
const renew = () => attempt(async () => { await post(`${path}/page`); await client.invalidateQueries({ queryKey: ['side'] }) }, 'The old address does not work any more')
</script>

<template>
  <section v-if="p" class="panel space-y-3 p-4 text-sm" aria-label="Medicines of this patient">
    <template v-if="can('pharmacy.health.see')"><h2 class="font-semibold">Takes now</h2><p v-if="!p.takes.length" class="text-quiet">Nothing that was handed out here.</p><ul class="space-y-2"><li v-for="t in p.takes" :key="t.name + t.since">{{ t.name }}<span class="block text-quiet">{{ t.dose }}, until around {{ formatDate(t.until) }}</span></li></ul></template>
    <UButton v-if="!record.archived && can('pharmacy.prescription.create')" size="sm" icon="i-lucide-plus" :to="newWith('pharmacy.prescription', { patientId: record.id }, { patientId: String(record.values.name) })">New prescription</UButton>
    <div v-if="p.fills.length" class="border-t border-line pt-3"><h3 class="font-medium">Handed out</h3><ul class="mt-1 space-y-1"><li v-for="f in p.fills.slice(0, 8)" :key="f.id"><RouterLink :to="`/pharmacy/bench/${f.id}`" class="link">{{ f.number }}</RouterLink><span class="text-quiet">, {{ formatDate(f.date) }}, {{ STATES[f.state]?.toLowerCase() }}</span></li></ul></div>
    <div class="border-t border-line pt-3"><h3 class="font-medium">Their page</h3><p class="text-quiet">{{ record.values.bornOn ? 'Here they see what lies ready and ask for more. It asks for their day of birth.' : 'Write down the day of birth first. Without it, the page cannot be opened.' }}{{ p.seenAt ? ` Opened ${formatMoment(p.seenAt)}.` : '' }}</p><p class="mt-1 flex flex-wrap gap-x-4 gap-y-1"><a :href="p.address" target="_blank" rel="noopener" class="link">See their page</a><button type="button" class="link" @click="copy">Copy its address</button><button v-if="type.canEdit" type="button" class="link" @click="renew">Make a new address</button></p></div>
  </section>
</template>

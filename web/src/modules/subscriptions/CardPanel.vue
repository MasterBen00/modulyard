<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatMoment } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { company } from '../../core/session'
import { qrPath } from '../../core/ui/qr'
import { apart, type Visit } from './shared'

const props = defineProps<{ type: RecordType; record: Rec }>()
const code = computed(() => props.record.values.code as string)
const picture = computed(() => qrPath(code.value))
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'visits', props.record.version]), queryFn: () => get<Visit[]>(`/api/m/subscriptions/cards/${props.record.id}/visits`) })
const print = () => window.print()
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Card">
    <svg :viewBox="`0 0 ${picture.size} ${picture.size}`" class="mx-auto w-full max-w-44 rounded bg-white" role="img" aria-label="QR code of the card"><path :d="picture.path" /></svg>
    <p class="text-center font-mono tracking-wide">{{ apart(code) }}</p>
    <p v-if="record.values.state === 'BLOCKED'" class="text-bad">This card is blocked.</p>
    <UButton v-else color="neutral" variant="outline" icon="i-lucide-printer" @click="print">Print the card</UButton>
  </section>
  <section v-if="data?.length" class="panel p-4 text-sm" aria-label="Visits">
    <h2 class="mb-2 font-semibold">Visits</h2>
    <ul class="space-y-2"><li v-for="(v, i) in data" :key="i"><span class="flex justify-between gap-3"><span class="min-w-0 break-words">{{ v.door }}</span><span class="shrink-0 text-quiet">{{ formatMoment(v.at) }}</span></span><span v-if="v.refused" class="text-bad">{{ v.refused }}</span></li></ul>
  </section>
  <Teleport to="body"><div class="member-card" aria-hidden="true"><div><strong>{{ company?.name }}</strong><p>{{ record.values.name }}</p><small>{{ apart(code) }}</small></div><svg :viewBox="`0 0 ${picture.size} ${picture.size}`"><path :d="picture.path" /></svg></div></Teleport>
</template>

<style>
.member-card { display: none; }
@media print {
  body:has(> .member-card) > *:not(.member-card) { display: none !important; }
  /* The size of a bank card. */
  .member-card { display: flex; justify-content: space-between; gap: 4mm; width: 85.6mm; height: 54mm; padding: 5mm; border: 1px dashed #999; border-radius: 3mm; color: #000; background: #fff; font-size: 11pt; }
  .member-card > div { display: flex; flex-direction: column; justify-content: space-between; min-width: 0; overflow-wrap: anywhere; }
  .member-card small { font-size: 7.5pt; }
  .member-card svg { flex: none; align-self: center; width: 34mm; shape-rendering: crispEdges; }
}
</style>

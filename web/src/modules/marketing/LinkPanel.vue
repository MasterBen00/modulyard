<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import CopyAddress from './CopyAddress.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: ['marketing-link', props.record.id], queryFn: () => get<{ address: string; people: number; presses: number; programs: number; answers: number }>(`/api/m/marketing/links/${props.record.id}`) })
</script>

<template>
  <section v-if="data" class="panel space-y-3 p-4 text-sm" aria-label="Tracked address">
    <h2 class="font-semibold">Tracked address</h2>
    <p v-if="record.archived">This link is archived, so its address does not work.</p>
    <template v-else><p class="text-quiet">Use this address on a poster, a website or in a message. It sends people on to the page.</p><CopyAddress :address="data.address" label="Tracked address" /></template>
    <dl class="space-y-1"><div class="flex justify-between gap-3"><dt class="text-quiet">People, about</dt><dd class="tabular-nums">{{ formatNumber(data.people) }}</dd></div><div class="flex justify-between gap-3"><dt class="text-quiet">Times pressed</dt><dd class="tabular-nums">{{ formatNumber(data.presses) }}</dd></div><div class="flex justify-between gap-3"><dt class="text-quiet">Form answers</dt><dd class="tabular-nums">{{ formatNumber(data.answers) }}</dd></div><div class="flex justify-between gap-3"><dt class="text-quiet">Programs, not counted</dt><dd class="tabular-nums">{{ formatNumber(data.programs) }}</dd></div></dl>
    <p class="text-quiet">One person counts once a day. We keep no addresses of visitors.</p>
  </section>
</template>

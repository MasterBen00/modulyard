<script setup lang="ts">
import { formatMoment } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { STATES } from './kit'
import { copy, useSide } from './side'

const props = defineProps<{ type: RecordType; record: Rec }>()
const { data: v } = useSide<{ times: { id: string; name: string; startsAt: string; state: string; hours: string | null }[]; address: string }>('charity.volunteer', props.record.id, `/api/charity/volunteers/${props.record.id}`)
</script>

<template>
  <section v-if="v" class="panel space-y-3 p-4 text-sm" aria-label="When they help"><h2 class="font-semibold">When they help</h2><p v-if="!v.times.length" class="text-quiet">Not yet.</p><ul v-else class="divide-y divide-line"><li v-for="t in v.times" :key="t.id" class="flex justify-between gap-3 py-2"><span class="min-w-0"><RouterLink :to="`/r/charity.shift/${t.id}`" class="link break-words">{{ t.name }}</RouterLink><span class="block text-quiet">{{ formatMoment(t.startsAt) }}</span></span><span class="shrink-0 text-quiet">{{ t.hours && Number(t.hours) ? `${Number(t.hours)} h` : STATES[t.state] }}</span></li></ul><p class="flex flex-wrap gap-x-4 gap-y-1 border-t border-line pt-3"><a :href="v.address" target="_blank" rel="noopener" class="link">Open their page</a><button type="button" class="link" @click="copy(v.address)">Copy the address</button></p></section>
</template>

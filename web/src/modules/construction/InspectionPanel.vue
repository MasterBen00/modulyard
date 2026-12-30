<script setup lang="ts">
import { computed } from 'vue'
import type { Rec, RecordType } from '../../core/records/types'
import { many } from './kit'

const props = defineProps<{ type: RecordType; record: Rec }>()
const lines = computed(() => (props.record.values.lines ?? []) as { result: string | null }[])
const answered = computed(() => lines.value.filter((l) => l.result).length)
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Walk through it"><h2 class="font-semibold">{{ record.values.state === 'DONE' ? 'This inspection is done' : 'Walk through it' }}</h2><p class="text-quiet">{{ answered }} of {{ lines.length }} answered{{ Number(record.values.bad) ? `, ${many(Number(record.values.bad), 'thing is', 'things are')} not good` : '' }}</p><UButton size="sm" icon="i-lucide-clipboard-check" :to="`/construction/inspection/${record.id}`">{{ record.values.state === 'DONE' ? 'See it' : 'Open it on the phone' }}</UButton></section>
</template>

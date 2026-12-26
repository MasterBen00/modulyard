<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import type { Audit } from './kit'

const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'audit', props.record.version]), queryFn: () => get<Audit>(`/api/assets/audits/${props.record.id}`) })
</script>

<template>
  <section v-if="data" class="panel space-y-3 p-4 text-sm" aria-label="Result">
    <h2 class="font-semibold">Result</h2>
    <dl class="space-y-1.5 tabular-nums">
      <div class="flex justify-between gap-3"><dt class="text-quiet">Should be there</dt><dd>{{ data.expected }}</dd></div>
      <div class="flex justify-between gap-3"><dt class="text-quiet">Found</dt><dd>{{ data.found }}</dd></div>
      <div class="flex justify-between gap-3"><dt class="text-quiet">{{ data.state === 'OPEN' ? 'Not seen yet' : 'Missing' }}</dt><dd :class="data.state === 'DONE' && data.missing ? 'text-bad' : ''">{{ data.state === 'OPEN' ? data.expected - data.found : data.missing }}</dd></div>
      <div class="flex justify-between gap-3"><dt class="text-quiet">Unexpected</dt><dd>{{ data.unexpected }}</dd></div>
    </dl>
    <UButton :to="`/asset/audit/${record.id}`" icon="i-lucide-scan-line">{{ data.state === 'OPEN' && data.canCount ? 'Look around' : 'See the list' }}</UButton>
  </section>
</template>

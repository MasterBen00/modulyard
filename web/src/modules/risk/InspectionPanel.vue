<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can, me } from '../../core/session'
import ActionsBox from './ActionsBox.vue'
import { answers, type Inspection } from './kit'

const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'answers', props.record.version]), queryFn: () => get<Inspection>(`/api/risk/inspections/${props.record.id}`) })
const mine = computed(() => props.record.values.assigneeId === me.value?.userId)
</script>

<template>
  <section v-if="data" class="panel space-y-3 p-4 text-sm" aria-label="Answers">
    <h2 class="font-semibold">Answers</h2>
    <template v-if="data.state === 'OPEN'"><UButton v-if="mine && can('risk.inspection.edit')" to="/inspect" icon="i-lucide-clipboard-check">Inspect now</UButton><p v-else class="text-quiet">{{ data.assignee ? `Waits for ${data.assignee}.` : 'Choose who inspects.' }}</p></template>
    <ol class="space-y-3">
      <li v-for="q in data.questions" :key="q.id">
        <span class="break-words">{{ q.text }}</span><span v-if="q.critical" class="text-quiet"> (important)</span>
        <span class="mt-0.5 flex items-center gap-1.5" :class="q.answer === 'BAD' ? 'font-medium text-bad' : 'text-quiet'"><UIcon v-if="q.answer" :name="q.answer === 'GOOD' ? 'i-lucide-check' : q.answer === 'BAD' ? 'i-lucide-x' : 'i-lucide-minus'" class="size-4 shrink-0" />{{ q.answer ? answers[q.answer] : q.kind === 'TEXT' && q.note ? '' : 'No answer yet' }}{{ q.number !== null ? `, ${formatNumber(q.number)} ${q.unit ?? ''}` : '' }}</span>
        <span v-if="q.note" class="block break-words">{{ q.note }}</span>
        <span v-if="q.photos.length" class="mt-1.5 flex flex-wrap gap-2"><a v-for="(p, i) in q.photos" :key="p" :href="`/api/risk/proof/${p}?preview=true`" target="_blank" rel="noopener"><img :src="`/api/risk/proof/${p}?preview=true`" :alt="`Photo ${i + 1} of ${q.text}`" loading="lazy" class="size-16 rounded-md border border-line object-cover" /></a></span>
      </li>
    </ol>
  </section>
  <ActionsBox :type :record :name="String(record.values.name)" />
</template>

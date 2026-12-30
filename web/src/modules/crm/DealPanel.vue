<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatMoment } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import ReasonDialog from './ReasonDialog.vue'
import FollowUps from './FollowUps.vue'
import TimelinePanel from './TimelinePanel.vue'
import ActionPlanPanel from './ActionPlanPanel.vue'
import QuotesPanel from './QuotesPanel.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Visit { stageId: string; stage: string; enteredAt: string; leftAt: string | null; seconds: number; person: string | null }
const { data } = useQuery({ queryKey: computed(() => ['crm', 'stages', props.record.id, props.record.version]), queryFn: () => get<{ alerts: string[]; visits: Visit[]; guide: string | null }>(`/api/m/crm/deals/${props.record.id}/stages`) })
const open = computed(() => props.record.values.state === 'OPEN' && !props.record.archived)
const closing = ref<'won' | 'lost' | null>(null)
const spent = (seconds: number) => {
  const days = Math.floor(seconds / 86400)
  const hours = Math.floor((seconds % 86400) / 3600)
  return days ? `${days} ${days === 1 ? 'day' : 'days'}` : hours ? `${hours} ${hours === 1 ? 'hour' : 'hours'}` : 'less than an hour'
}
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Stages">
    <div v-if="open && type.canEdit" class="mb-4 flex gap-2">
      <UButton icon="i-lucide-trophy" class="flex-1 justify-center" @click="closing = 'won'">Won</UButton>
      <UButton color="neutral" variant="outline" icon="i-lucide-circle-x" class="flex-1 justify-center" @click="closing = 'lost'">Lost</UButton>
    </div>
    <p v-for="a in data?.alerts" :key="a" class="mb-3 flex items-start gap-2"><UIcon name="i-lucide-triangle-alert" class="mt-0.5 size-4 shrink-0 text-warning" />{{ a }}</p>
    <div v-if="data?.guide" class="mb-4 border-l-2 border-primary pl-3"><h2 class="mb-1 font-semibold">In this stage</h2><p class="break-words whitespace-pre-line">{{ data.guide }}</p></div>
    <h2 class="mb-2 font-semibold">Time in each stage</h2>
    <USkeleton v-if="!data" class="h-16" aria-label="Loading" />
    <ol v-else class="space-y-2">
      <li v-for="v in data.visits" :key="v.enteredAt" class="flex items-start justify-between gap-3"><span class="min-w-0"><span class="block font-medium break-words">{{ v.stage }}</span><span class="block text-quiet">{{ formatMoment(v.enteredAt) }}</span></span><span class="shrink-0 tabular-nums" :class="v.leftAt && 'text-quiet'">{{ spent(v.seconds) }}{{ v.leftAt ? '' : ' so far' }}</span></li>
    </ol>
  </section>
  <QuotesPanel :id="record.id" :key="`${record.id}-${record.version}`" />
  <ActionPlanPanel :id="record.id" :editable="type.canEdit && !record.archived" />
  <FollowUps :type :record />
  <TimelinePanel :type :record />
  <ReasonDialog v-if="closing" :title="closing === 'won' ? 'Mark as won' : 'Mark as lost'" :path="`/api/m/crm/deals/${record.id}/close`" :won="closing === 'won'" :done="closing === 'won' ? 'Won. Well done!' : 'Marked as lost'" @close="closing = null" />
</template>

<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatNumber } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import ProofPanel from './ProofPanel.vue'
import SayDialog from './SayDialog.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Finding { id: string; number: string; title: string; kind: string; requirement: string | null; open: number; closed: number }
interface Audit { inspectionId: string | null; inspection: string | null; inspectionState: string | null; score: string | null; findings: Finding[]; canWork: boolean; canReport: boolean; waiting: string | null }
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'audit', props.record.version]), queryFn: () => get<Audit>(`/api/risk/audits/${props.record.id}`) })
const kinds: Record<string, string> = { MAJOR: 'Serious', MINOR: 'Minor', IDEA: 'Could be better', GOOD: 'Good example' }
const asking = ref(false)
</script>

<template>
  <section v-if="data && record.values.state !== 'PLANNED'" class="panel space-y-3 p-4 text-sm" aria-label="Findings">
    <h2 class="font-semibold">Findings</h2>
    <p v-if="data.inspectionId"><RouterLink class="link" :to="`/r/risk.inspection/${data.inspectionId}`">Questions {{ data.inspection }}</RouterLink>{{ data.score !== null ? `, ${formatNumber(data.score)}% good` : '' }}</p>
    <p v-if="!data.findings.length" class="text-quiet">Nothing yet.</p>
    <ul v-else class="space-y-2"><li v-for="f in data.findings" :key="f.id"><RouterLink :to="`/r/risk.finding/${f.id}`" class="link break-words">{{ f.title }}</RouterLink><span class="block text-xs" :class="f.kind === 'MAJOR' && !f.open && !f.closed ? 'text-bad' : 'text-quiet'">{{ kinds[f.kind] }}{{ f.kind === 'GOOD' ? '' : f.open ? `, ${f.open} open` : f.closed ? ', put right' : ', no action yet' }}</span></li></ul>
    <div class="flex flex-wrap gap-2">
      <UButton v-if="data.canWork" :to="newWith('risk.finding', { auditId: record.id }, { auditId: String(record.values.name) })" color="neutral" variant="outline" icon="i-lucide-plus">Add a finding</UButton>
      <UButton v-if="data.canReport && !data.waiting" icon="i-lucide-file-check" @click="asking = true">Make the report</UButton>
    </div>
    <p v-if="data.waiting" class="text-quiet">{{ data.waiting }}</p>
  </section>
  <ProofPanel :type :record />
  <SayDialog v-if="asking" title="Make the report" about="After this the questions, answers and findings stay as they are. Actions can still be planned." label="Conclusion" field="text" :path="`/api/risk/audits/${record.id}/report`" button="Make the report" done="The report is made" @close="asking = false" />
</template>

<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import ProofPanel from './ProofPanel.vue'
import SayDialog from './SayDialog.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Task { canFinish: boolean; canExcuse: boolean; waiting: string | null; inspectionId: string | null; inspection: string | null; inspectionState: string | null; canInspect: boolean }
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'task', props.record.version]), queryFn: () => get<Task>(`/api/risk/tasks/${props.record.id}`) })
const asking = ref<'finish' | 'excuse' | ''>('')
</script>

<template>
  <section v-if="data && (data.canFinish || data.canExcuse || data.inspectionId)" class="panel space-y-3 p-4 text-sm" aria-label="This time">
    <h2 class="font-semibold">This time</h2>
    <p v-if="data.waiting" class="text-quiet">{{ data.waiting }}</p>
    <p v-if="data.inspectionId"><RouterLink class="link" :to="`/r/risk.inspection/${data.inspectionId}`">Inspection {{ data.inspection }}</RouterLink></p>
    <div class="flex flex-wrap gap-2">
      <UButton v-if="data.canInspect" to="/inspect" icon="i-lucide-clipboard-check">Inspect now</UButton>
      <UButton v-else-if="data.canFinish && !data.waiting" icon="i-lucide-check" @click="asking = 'finish'">It is done</UButton>
      <UButton v-if="data.canExcuse" color="neutral" variant="outline" @click="asking = 'excuse'">Excuse</UButton>
    </div>
  </section>
  <ProofPanel :type :record />
  <SayDialog v-if="asking === 'finish'" title="It is done" label="What was done, or what came out" field="text" optional :path="`/api/risk/tasks/${record.id}/finish`" button="Save as done" done="Done" @close="asking = ''" />
  <SayDialog v-if="asking === 'excuse'" title="Excuse this time" about="It stays on record that it was due, and that you excused it." label="Why it does not have to be done" field="text" :path="`/api/risk/tasks/${record.id}/excuse`" button="Excuse" done="Excused" @close="asking = ''" />
</template>

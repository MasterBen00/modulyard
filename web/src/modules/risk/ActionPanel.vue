<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import ProofPanel from './ProofPanel.vue'
import SayDialog from './SayDialog.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface View { canFinish: boolean; canConfirm: boolean; canCancel: boolean; waiting: string | null }
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'action', props.record.version]), queryFn: () => get<View>(`/api/risk/actions/${props.record.id}`) })
const asking = ref<'finish' | 'worked' | 'failed' | 'cancel' | ''>('')
const path = computed(() => `/api/risk/actions/${props.record.id}/`)
</script>

<template>
  <section v-if="data && (data.waiting || data.canFinish || data.canCancel)" class="panel space-y-3 p-4 text-sm" aria-label="Next step">
    <h2 class="font-semibold">Next step</h2>
    <p v-if="data.waiting">{{ data.waiting }}</p>
    <div class="flex flex-wrap gap-2">
      <UButton v-if="data.canFinish" :disabled="!!data.waiting" icon="i-lucide-check" @click="asking = 'finish'">It is done</UButton>
      <template v-if="data.canConfirm"><UButton icon="i-lucide-check-check" @click="asking = 'worked'">It worked</UButton><UButton color="neutral" variant="outline" @click="asking = 'failed'">It did not work</UButton></template>
      <UButton v-if="data.canCancel" color="neutral" variant="ghost" @click="asking = 'cancel'">Not needed</UButton>
    </div>
  </section>
  <ProofPanel :type :record />
  <SayDialog v-if="asking === 'finish'" title="It is done" about="Someone else then sees whether it worked." label="What was done" field="text" day="See whether it worked on" :path="path + 'finish'" button="Save as done" done="Done. Someone else confirms that it worked." @close="asking = ''" />
  <SayDialog v-if="asking === 'worked'" title="It worked" label="How you know" field="note" :more="{ worked: true }" :path="path + 'confirm'" button="Confirm" done="Confirmed" @close="asking = ''" />
  <SayDialog v-if="asking === 'failed'" title="It did not work" about="The action is open again, and what was tried stays in the history." label="What is still wrong" field="note" :more="{ worked: false }" :path="path + 'confirm'" button="Open it again" done="The action is open again" @close="asking = ''" />
  <SayDialog v-if="asking === 'cancel'" title="Not needed" label="Why it is not needed" field="text" :path="path + 'cancel'" button="Close it" done="Closed as not needed" @close="asking = ''" />
</template>

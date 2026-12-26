<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { api, type Version } from './documents'

const props = defineProps<{ versions: Version[] }>()
const emit = defineEmits<{ close: [] }>()
const from = ref(props.versions[1]!.number)
const to = ref(props.versions[0]!.number)
const document = props.versions[0]!.document
const { data, error } = useQuery({
  queryKey: computed(() => ['documents', 'compare', document, from.value, to.value]),
  queryFn: () => get<{ from: Version; to: Version; lines: { change: 'SAME' | 'ADDED' | 'REMOVED'; text: string }[] | null; problem: string | null }>(`${api}/${document}/compare?from=${from.value}&to=${to.value}`),
})
const looks = { SAME: '', ADDED: 'bg-success/10', REMOVED: 'bg-error/10 line-through decoration-error/50' }
const signs = { SAME: ' ', ADDED: '+', REMOVED: '-' }
const words = { SAME: '', ADDED: 'Added: ', REMOVED: 'Removed: ' }
</script>

<template>
  <ModalDialog title="Compare versions" wide @close="emit('close')">
    <div class="mb-4 grid grid-cols-2 gap-3 text-sm">
      <div v-for="side in ['from', 'to'] as const" :key="side" class="min-w-0">
        <label class="mb-1.5 block font-medium" :for="`compare-${side}`">{{ side === 'from' ? 'Earlier' : 'Later' }}</label>
        <select v-if="side === 'from'" :id="`compare-${side}`" v-model.number="from" class="input"><option v-for="v in versions" :key="v.id" :value="v.number">Version {{ v.number }}</option></select>
        <select v-else :id="`compare-${side}`" v-model.number="to" class="input"><option v-for="v in versions" :key="v.id" :value="v.number">Version {{ v.number }}</option></select>
        <p class="mt-1.5 break-words text-quiet">{{ data?.[side].note ?? 'No note' }}</p>
      </div>
    </div>
    <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="h-40" aria-label="Loading" />
    <p v-else-if="data.problem" class="text-sm text-quiet">{{ data.problem }}</p>
    <p v-else-if="!data.lines?.length" class="text-sm text-quiet">The text is the same.</p>
    <ol v-else class="max-h-[55dvh] overflow-y-auto rounded-lg border border-line py-1 text-sm" aria-label="Changes" tabindex="0">
      <li v-for="(l, i) in data.lines" :key="i" class="flex gap-2 px-3 py-0.5" :class="looks[l.change]"><span aria-hidden="true" class="w-3 shrink-0 text-quiet">{{ signs[l.change] }}</span><span class="min-w-0 break-words"><span class="sr-only">{{ words[l.change] }}</span>{{ l.text || '\u00a0' }}</span></li>
    </ol>
  </ModalDialog>
</template>

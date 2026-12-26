<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoment } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import FileButton from '../../core/ui/FileButton.vue'
import { attempt } from '../../core/ui/toast'
import { useRefresh, type Proof } from './kit'

const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'proof', props.record.version]), queryFn: () => get<{ files: Proof[]; canAdd: boolean }>(`/api/risk/proof/of/${props.type.key}/${props.record.id}`) })
const refresh = useRefresh()
const busy = ref(false)
async function add(event: Event) {
  const box = event.target as HTMLInputElement
  busy.value = true
  for (const file of [...(box.files ?? [])]) {
    const form = new FormData()
    form.append('file', file)
    if (!(await attempt(() => post(`/api/risk/proof/of/${props.type.key}/${props.record.id}`, form), 'Proof added'))) break
  }
  box.value = ''
  busy.value = false
  await refresh()
}
</script>

<template>
  <section v-if="data" class="panel space-y-3 p-4 text-sm" aria-label="Proof">
    <h2 class="font-semibold">Proof</h2>
    <p v-if="!data.files.length" class="text-quiet">Nothing yet.</p>
    <ul v-else class="space-y-2">
      <li v-for="f in data.files" :key="f.id" class="flex items-start gap-2">
        <UIcon :name="f.type.startsWith('image/') ? 'i-lucide-image' : 'i-lucide-file-text'" class="mt-0.5 size-4 shrink-0 text-quiet" />
        <span class="min-w-0"><a class="link break-words" :href="`/api/risk/proof/${f.id}?preview=true`" target="_blank" rel="noopener">{{ f.name }}</a><span class="block text-xs text-quiet" :title="`SHA-256 ${f.sha256}`">{{ f.person }}, {{ formatMoment(f.at) }}</span></span>
      </li>
    </ul>
    <template v-if="data.canAdd"><FileButton label="Add proof" accept=".pdf,.png,.jpg,.jpeg,.webp,.docx,.xlsx" multiple :busy @change="add" /><p class="text-xs text-quiet">Proof keeps its file, day and person. It cannot be removed.</p></template>
  </section>
</template>

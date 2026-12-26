<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { typesQuery, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'
import MakeDialog from './MakeDialog.vue'
import { api } from './documents'

defineProps<{ type: RecordType; record: Rec }>()
const types = useQuery(typesQuery)
const choices = computed(() => (types.data.value ?? []).filter((t) => !t.key.startsWith('documents.')).sort((a, b) => a.title.localeCompare(b.title)))
const kind = ref('')
const { data } = useQuery({ queryKey: computed(() => ['documents', 'gaps', kind.value]), queryFn: () => get<{ key: string; title: string }[]>(`${api}/templates/gaps${kind.value ? `?type=${kind.value}` : ''}`) })
const making = ref(false)
const gap = (key: string) => `{{${key}}}`
const copy = (key: string) => attempt(() => navigator.clipboard.writeText(gap(key)), 'Copied')
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Use this template">
    <h2 class="font-semibold">Use this template</h2>
    <p class="mt-1 mb-3 text-quiet">Fill it from a record and keep it as a PDF.</p>
    <UButton v-if="can('documents.document.create') && !record.archived" icon="i-lucide-file-plus-2" @click="making = true">Make a document</UButton>
  </section>
  <section class="panel p-4 text-sm" aria-label="Gaps">
    <h2 class="font-semibold">Gaps you can use</h2>
    <p class="mt-1 mb-3 text-quiet">Press a gap to copy it, then paste it into the text. Start a line with # for a heading or - for a list, and put ** around bold words.</p>
    <select v-model="kind" class="input mb-3" aria-label="Show gaps for"><option value="">For every document</option><option v-for="t in choices" :key="t.key" :value="t.key">{{ t.title }}</option></select>
    <ul class="max-h-80 divide-y divide-line overflow-y-auto"><li v-for="g in data" :key="g.key"><button type="button" class="w-full rounded px-1 py-1.5 text-left hover:bg-raised" @click="copy(g.key)"><span class="block">{{ g.title }}</span><code class="block text-xs break-all text-quiet">{{ gap(g.key) }}</code></button></li></ul>
  </section>
  <MakeDialog v-if="making" :template="{ id: record.id, name: String(record.values.name) }" @close="making = false" />
</template>
